# CLAUDE.md

Este archivo guía a Claude Code (claude.ai/code) cuando trabaja con código en este repositorio.

## Qué es esto

`cafeteria-api` — una API REST en Spring Boot 4.1 / Java 21 para una cadena de cafeterías. Sirve a dos frontends distintos: una app de pedidos para clientes y un panel interno para el personal (pedidos, inventario, turnos, métricas). Usa Oracle como base de datos.

## Comandos

```bash
./gradlew build          # compila + testea + empaqueta
./gradlew bootRun         # levanta la API en :8080
./gradlew test            # corre todos los tests
./gradlew test --tests "com.cafeteria.api.ApiApplicationTests"   # un solo test
```

En Windows fuera de Git Bash, usar `gradlew.bat` en vez de `./gradlew`.

```bash
# Docker (ver Dockerfile / docker-compose.yml)
cp .env.example .env      # y rellenar los secretos
docker compose up --build             # API contra un Oracle externo (DB_HOST en .env)
docker compose --profile with-db up --build   # + un Oracle local vacio de conveniencia
```

La imagen es multi-stage (build con JDK 21 + runtime con JRE 21, usuario no-root). El build **salta los tests** porque `contextLoads` es `@SpringBootTest` y necesita Oracle vivo. Los secretos y la config de BD se inyectan por variables de entorno (nunca se copian a la imagen; `secrets.properties` y `.env` estan en `.dockerignore`).

**Antes de arrancar:** la app resuelve los secretos (contraseñas de BD, secreto JWT, claves de registro) desde variables de entorno o desde `./secrets.properties` (gitignored). Sin esos valores **no arranca** (fail-closed). Para desarrollo, copiar `secrets.properties.example` a `secrets.properties` y rellenarlo. `application.properties` ya no contiene secretos, solo referencias `${VAR}`.

Este repo no tiene Flyway/Liquibase — el esquema de Oracle, las vistas, los triggers y los grants por rol se crean con scripts SQL externos (mencionados en comentarios como "Script 4", "Script 6", etc.) que viven fuera de este código. La API asume que ese esquema ya existe. Debe haber una instancia de Oracle accesible en `//localhost:1521/XEPDB1` (ver `application.properties`) para que la app arranque o para tests que toquen algún datasource.

## Arquitectura

### Dos datasources, una sola JVM, frontera de seguridad dura

El hecho arquitectónico central de este código: la app se conecta a Oracle como **dos usuarios de BD distintos**, cada uno con su propio pool de conexiones, `EntityManagerFactory` y `PlatformTransactionManager`, cableados por paquete:

- **`clienteDataSource`** (`ClienteDataSourceConfig`, `@Primary`) — se conecta como `CAFETERIA_CLIENTE_APP`. Es dueño de los paquetes `menu`, `cliente`, `sucursal`, `pedido` (el lado de cara al cliente: ver menú/sucursales, registrarse, gestionar su perfil, crear/pagar sus propios pedidos).
- **`empleadoDataSource`** (`EmpleadoDataSourceConfig`) — se conecta como `CAFETERIA_EMPLEADO_APP`. Es dueño del paquete `interno` (lado del personal: gestión de pedidos, inventario, turnos, métricas, ventas de mostrador).

Cada declaración `@EnableJpaRepositories(basePackages = ...)` fija los repositorios de ese árbol de paquetes al `EntityManagerFactory`/`TransactionManager` correspondiente. **Cualquier repositorio/entidad nueva debe ir en el paquete correcto**, o no quedará cableada al datasource cuyo usuario de BD realmente tiene permiso de tocarla. Los métodos de servicio que escriben deben nombrar explícitamente el transaction manager, ya que ninguno de los dos es el default global fuera de las búsquedas `@Primary`:

```java
@Transactional("clienteTransactionManager")   // o "empleadoTransactionManager"
```

Esto es defensa en profundidad a propósito: aunque el código de la aplicación tenga un bug, los grants de Oracle subyacentes (`ROL_CLIENTE` vs `ROL_EMPLEADO`/`ROL_SUPERVISOR`) bloquean el acceso a tablas fuera de alcance a nivel de BD (`ORA-00942`/`ORA-01031`).

Algunas entidades son proyecciones de solo lectura sobre vistas de Oracle, marcadas `@Immutable` (por ejemplo `PedidoClienteVista` → `VW_PEDIDOS_CLIENTE`, `PedidoEmpleadoVista`). Usar estas para los caminos de lectura en vez de armar joins a mano.

### Autenticación: login unificado, JWT, rol en el claim

`auth/` es código compartido que habla con **ambos** datasources. Está dividido por responsabilidad (SRP): `RegistroService` (alta de cuentas), `SesionService` (login + logout), `PasswordService` (cambio de contraseña) y `CredencialService`, que consulta una lista de `OrigenCuenta` (`OrigenCuentaCliente` y `OrigenCuentaTrabajador`, ordenados con `@Order`): agregar un tercer tipo de cuenta es añadir otra implementación, sin editar los servicios (OCP). Cada origen tiene un `identificador()` único y marca con él las `Credenciales` que produce (campo `origen`): al guardar un cambio, la cuenta vuelve siempre a ese origen y nunca se deduce del rol (dos orígenes con el mismo identificador impiden arrancar). El estado en memoria de la sesión (`TokenBlacklistService`, `InvalidacionSesionService`, `IntentosLoginService`) se consume por las interfaces `RevocacionTokens`, `InvalidacionSesiones` y `ControlIntentosLogin`, para poder cambiarlo por un almacén compartido sin tocar a los consumidores. No hay una abstracción de "usuario" de Spring Security más allá de un claim del JWT:

- `JwtService` firma/parsea tokens HS256 con un claim `rol` (nombres de rol: `CLIENTE`, `BARISTA`, `CAJERO`, `SUPERVISOR`, `ADMIN`).
- `JwtAuthFilter` lee `Authorization: Bearer <token>` y, si es válido, deja un `UsernamePasswordAuthenticationToken` en el contexto con una única authority `ROLE_<rol>`. Sin token (o inválido) la petición sigue como anónima, y las rutas protegidas devuelven 401 (no 403) vía el `authenticationEntryPoint` en `SecurityConfig`, que escribe un JSON con la forma de `ErrorResponse` (`error/RespuestaErrorJson`; el 403 del `accessDeniedHandler` igual).
- Solo `POST /api/auth/login` y `POST /api/auth/registro` son públicos; `POST /api/auth/logout` y `PUT /api/auth/password` exigen token (sin él, 401). `POST /api/auth/logout` revoca el token actual: `TokenBlacklistService` mantiene en memoria el `jti` de cada token deslogueado hasta su expiración natural, y `JwtAuthFilter` lo rechaza como inválido a partir de ahí. Es en memoria a propósito (no hay tabla para esto en el esquema externo y la API corre en una sola instancia) — si se despliega con más de una instancia hay que reemplazarlo por un almacén compartido.
- **Auditoría 2026-11-16:** `JwtService` exige `iss`/`aud` propios, `jti`/`sub`/`iat`/`exp` y un `rol` conocido, y la API no arranca con un secreto <32 bytes o de plantilla ni con una vida >7 días (8 h por defecto). `JwtAuthFilter` revalida cada ≤60 s en la BD (`VigenciaCuentaService`) que la cuenta siga `ACTIVO` y con el mismo rol: una baja no espera 24 h. Correo único: `CorreoElectronico` + `CredencialService.emailRegistrado` (mayúsculas, espacios y alias `+etiqueta`) y los índices únicos `UPPER(email)` de la BD; el cambio de contraseña tiene bloqueo por cuenta; el registro tiene cupo propio (20/h por IP), las IPv6 se agrupan por /64, `LimiteCuerpoFilter` limita el cuerpo a 64 KB, hay un tope de 10 pedidos pendientes de pago por cliente, topes de filas en los listados y BARISTA/CAJERO solo operan los pedidos de su sucursal (`AlcanceSucursal`). Si `JwtAuthFilter` pasa a depender de algo que use el `PasswordEncoder`, `SecurityConfig.passwordEncoder()` debe seguir siendo `static` (si no, ciclo y la API no arranca; `ArranqueSeguridadTests`). Informe: `informes/auditoria-seguridad-api-2026-11-16.md`.
- Cambiar la contraseña invalida **todos** los tokens previos de ese usuario: `PasswordService` llama a `InvalidacionSesionService` (marca en memoria un "inválido antes de T" por email) y `JwtAuthFilter` rechaza los tokens con `iat` anterior. Misma limitación de memoria que la blacklist.
- Rate limiting (`RateLimitingFilter`, ventana fija en memoria, corre dentro de la cadena de Spring Security tras `JwtAuthFilter`; ambos filtros están excluidos del registro como filtros de servlet en `SecurityConfig`): auth sensible (POST login/registro, PUT password) 10/min por IP; todo `/api/**` 300/min por IP; 120/min por usuario autenticado (email del JWT). Exentos `OPTIONS`, el webhook de Stripe y `/error`; al exceder, 429 JSON con `Retry-After`. La IP real la resuelve `ResolutorIpCliente`: `X-Forwarded-For` (de derecha a izquierda) solo si la conexión viene de un proxy confiable (`app.rate-limit.proxies-confiables`, por defecto loopback y rangos privados), porque detrás de ngrok y Docker la IP del socket es siempre la del proxy. Además, `IntentosLoginService` bloquea el login por cuenta (5 contraseñas erróneas en 15 min por email → 429) y `CredencialService` hace un bcrypt contra un hash ficticio si el email no existe (oráculo de tiempo). Todos los límites son configurables (`RATE_LIMIT_*`, `LOGIN_*`, ver `.env.example`); el estado es en memoria, con la misma limitación de una sola instancia que la blacklist.
- Errores: `ApiExceptionHandler` (`@RestControllerAdvice`) devuelve un JSON uniforme con el mensaje de negocio y los errores de validación; nunca expone el stack trace, el texto de excepciones internas ni errores de Oracle: lo no previsto sale como 500 con "Código de referencia: xxxxxxxx" y el detalle va al log con ese código (`spring.web.error.include-message=never`). `/error` es público (si no, un error en una petición sin token se enmascara como 401 vacío). El flag `app.pagos.simulacion-habilitada` debe ir en `false` en producción para que el cliente no pueda autoconfirmar su pago.
- Toda la autorización está centralizada en la cadena `authorizeHttpRequests` de `SecurityConfig`, por patrón de URL — **no hay `@PreAuthorize`/`@Secured`** en ninguna parte del código. Al agregar un endpoint nuevo, la regla de acceso se añade ahí, no en el método del controller.
- `Authentication.getName()` en los controllers es el email del usuario; los servicios vuelven a buscar la fila de cliente/trabajador por email en cada llamada en vez de confiar en un principal más rico.

**Modelo de registro:** el registro público (`POST /api/auth/registro`, `RegistroService`) crea **siempre** un `CLIENTE`. El `RegistroRequest` exige nombre, email, contraseña (8–72) y **teléfono obligatorio de exactamente 10 dígitos** (`@Pattern("\\d{10}")`). El personal (BARISTA/CAJERO/SUPERVISOR/ADMIN) lo da de alta un **ADMIN** vía `POST /api/interno/trabajadores` (`TrabajadorAdminService`, restringido a `hasRole("ADMIN")` en `SecurityConfig`), eligiendo el rol explícitamente. Ya no existe la "clave mágica" de registro. Como el primer admin no puede crearse por API (no hay admin todavía), se siembra a mano con [db/seed_primer_admin.sql](db/seed_primer_admin.sql).

**Autoservicio del cliente:** el cliente autenticado (rol `CLIENTE`) gestiona su propia cuenta vía `ClienteController` / `ClienteService`: consulta su perfil (`GET /api/clientes/me`) y **actualiza sus datos** editables —nombre y teléfono, mismo patrón de validación de 10 dígitos— con `PUT /api/clientes/me`. La escritura sigue la misma restricción que el cambio de contraseña: como `ROL_CLIENTE` **no tiene SELECT sobre la tabla base `CLIENTES`**, el update va por una query `@Modifying` dedicada en `ClienteRepository` (no se carga la entidad) y necesita un grant `UPDATE` por columna en Oracle — ver [db/fix_grant_update_datos_cliente.sql](db/fix_grant_update_datos_cliente.sql) (análogo a [db/fix_grant_update_password_cliente.sql](db/fix_grant_update_password_cliente.sql)). El **historial de compras** es `GET /api/pedidos/historial` (`PedidoService.historialCompras`): igual que `GET /api/pedidos` pero filtrando los pedidos que quedaron en `PENDIENTE_PAGO`, es decir solo las compras que el cliente llegó a pagar.

### Dos flujos de pedido que convergen en una sola cola

- **Pedidos en línea** (`pedido/` en el datasource cliente): `PedidoService.crear` (pedido y consultas) → `PagoPedidoService.pagar` (registra un `Pago`, el pedido queda `PENDIENTE_PAGO`) → `confirmarPago` delega en la abstracción `PasarelaPago` e `iniciarPagoEnLinea` usa `PasarelaCobroOnline` (DIP), un puerto sin tipos de ningún proveedor (`verificarDisponible`, `crearCobro`, `recuperarCobro` → `CobroOnline`) que solo habla con la pasarela: las reglas del pago (pedido del cliente, `PENDIENTE_PAGO`, un pago por pedido, guardar el `Pago`, resolver el doble clic) viven en `PagoPedidoService`. Hoy las implementan `PasarelaPagoSimulada` (en `interno/pedido/`, datasource **empleado**, aprueba el pago en el acto) y `StripePaymentService` (sin acceso a BD ni transacción: la llamada a Stripe no retiene una conexión); para conectar otra pasarela se agrega otra implementación sin tocar `PagoPedidoService`. La regla "este pedido es del cliente autenticado" vive solo en `PedidosDelCliente`, y el cálculo de líneas/total compartido con la venta de mostrador en `LineasPedido`.
- **Ventas de mostrador** (`interno/venta/`, `VentaMostradorService`, solo datasource empleado): el personal arma el pedido y se cobra en la misma petición — el `PagoVenta` se inserta ya `APROBADO`, sin paso de confirmación aparte.

En ambos casos, un trigger de Oracle (`TRG_PAGOS_APROBADO`) — no código de la aplicación — genera el código de retiro (`codigo_retiro`) y pasa el pedido a `PAGADO` cuando una fila de pago queda `APROBADO`. Después de escribir/aprobar un pago, el código vuelve a leer la fila del pedido en vez de construir en Java el estado post-trigger.

**Convención a respetar**: los precios de cada ítem siempre se releen de la tabla de menú/inventario en el servidor y nunca se confían del cuerpo de la petición (ver los loops de búsqueda de precio en `PedidoService.crear` y `VentaMostradorService.crear`).

### Mapa de paquetes

- `auth/` — login, registro, emisión/validación de JWT (cruza ambos datasources)
- `menu/`, `cliente/`, `sucursal/`, `pedido/` — dominio de cara al cliente, `clienteDataSource`
- `interno/pedido/`, `interno/venta/`, `interno/producto/`, `interno/imagen/` (subida de fotos a Supabase Storage, sin Oracle), `interno/trabajador/`, `interno/turno/`, `interno/metrica/`, `interno/sucursal/` — dominio de cara al personal, `empleadoDataSource`
- `config/` — las dos configuraciones de datasource más `SecurityConfig`

### Convenciones

- Los DTOs son records de Java bajo un subpaquete `dto/` por feature; se validan con `@Valid` + anotaciones de Jakarta Bean Validation en la frontera del controller. Todo texto de entrada lleva `@Size` máximo (contraseñas ≤72 y, además, ≤72 bytes UTF-8), los números `@Positive`/`@Min`/`@Max`/`@Digits`, las listas un tope de elementos, y los `@PathVariable` `@Positive`; sigue esa convención en los DTOs y parámetros nuevos.
- Las entidades usan Lombok (`@Getter`/`@Setter` o similar) y anotaciones JPA planas, mapeadas al esquema `CAFETERIA_APP` de Oracle (ver `hibernate.default_schema` en las configs de datasource).
- Los errores de dominio se lanzan como `ResponseStatusException` con mensaje en español directamente desde los servicios (`ApiExceptionHandler` los convierte en el JSON uniforme); las búsquedas que no deberían revelar existencia (p. ej. el pedido de otro usuario) devuelven 404 a propósito en vez de 403/401.
- Los comentarios de código y mensajes de error están en español en todo el proyecto; mantener eso al editar archivos existentes.
- **Índices y búsquedas**: todo `findBy...IgnoreCase` genera `upper(col) = upper(?)` y no usa el índice único normal; las búsquedas por email dependen de los índices `UPPER(email)` del script 10 (`scrit BD cofy/`). Antes de agregar una consulta por una columna nueva, revisar con `EXPLAIN PLAN` que no sea `TABLE ACCESS FULL`.
- **Estados de pedido y de pago**: usar `EstadoPedido` y `EstadoPago` (paquete `pedido`) en el código, no cadenas como `"PAGADO"`; las reglas de paso del tablero (`siguienteEnTablero`, `sePuedeEntregar`) viven en el enum. Las entidades siguen guardando el texto (no hay `@Enumerated`). Lo que solo admite texto fijo (`@Pattern`, el JPQL de `cancelarPendientesSinPago`) está vigilado por `EstadoPedidoTests`: si agregas un estado, esa prueba te dice qué actualizar.
- **Caché HTTP**: las respuestas públicas del catálogo (`/api/menu`, `/api/sucursales`) pasan por `CatalogoCacheControl` (`Cache-Control: max-age=60, public`, `app.cache.http-max-age-seg`); sin eso Spring Security manda `no-store`. El detalle de pedido (`GET /api/pedidos/{id}`) lee `VW_DETALLE_PEDIDO_CLIENTE` (script 11, debe existir antes de arrancar).
- El CORS lo configura `SecurityConfig` desde `app.cors.allowed-origins` (variable `CORS_ALLOWED_ORIGINS`, lista separada por comas), con `http://localhost:4200` (el frontend Angular de desarrollo) como valor por defecto. Solo para `/api/**`, métodos GET/POST/PUT/DELETE, cabeceras `Authorization`, `Content-Type`, `Accept` y `ngrok-skip-browser-warning` (si el frontend manda otra cabecera propia hay que añadirla), expone `Retry-After`, sin credenciales, `maxAge` 3600. `OrigenesCors` valida los orígenes al arrancar: **la API no arranca** si alguno es `*`, no es `http(s)://` o trae ruta o barra final. En producción no debe incluir `localhost` (`SEG-14`).
- Las pruebas de seguridad (rate limiting, CORS, errores, validación de DTOs, login) no necesitan Oracle (`@WebMvcTest` y pruebas unitarias); `ApiApplicationTests` sí. Verificadas el 2026-10-25 sobre los paquetes `config`, `auth`, `error`, `validacion`, `interno` y `menu` (103 pruebas, 0 fallos).
