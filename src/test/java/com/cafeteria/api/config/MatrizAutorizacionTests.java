package com.cafeteria.api.config;

import com.cafeteria.api.auth.InvalidacionSesionService;
import com.cafeteria.api.auth.JwtAuthFilter;
import com.cafeteria.api.auth.JwtService;
import com.cafeteria.api.auth.TokenBlacklistService;
import com.cafeteria.api.auth.VigenciaCuenta;
import com.cafeteria.api.error.RespuestaErrorJson;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * Matriz de autorización completa: cada ruta de la API contra cada rol, sobre la cadena
 * REAL de Spring Security ({@code SecurityConfig}) y con un controlador comodín que
 * responde 200 a todo. Si una ruta nueva queda sin regla o con una regla más abierta de
 * lo previsto, esta prueba falla. Además: escalada de rol, tokens falsificados, revocados,
 * de cuentas dadas de baja y de sesiones invalidadas. No necesita Oracle.
 */
@WebMvcTest(controllers = MatrizAutorizacionTests.Eco.class)
@Import({SecurityConfig.class, RateLimitingFilter.class, ResolutorIpCliente.class,
        RespuestaErrorJson.class, JwtAuthFilter.class, JwtService.class,
        TokenBlacklistService.class, InvalidacionSesionService.class,
        MatrizAutorizacionTests.Eco.class})
@TestPropertySource(properties = {
        "app.jwt.secret=clave-de-prueba-de-al-menos-32-bytes-ok!",
        "app.jwt.expiration-ms=3600000",
        "app.cors.allowed-origins=https://app.ejemplo.com",
        "app.rate-limit.auth-por-ip=100000",
        "app.rate-limit.general-por-ip=100000",
        "app.rate-limit.por-usuario=100000",
        "app.rate-limit.registro-por-ip=100000"
})
class MatrizAutorizacionTests {

    /** Responde 200 a cualquier ruta de la API: solo importa si la seguridad la deja pasar. */
    @RestController
    static class Eco {
        @RequestMapping("/api/**")
        ResponseEntity<String> cualquiera() {
            return ResponseEntity.ok("ok");
        }
    }

    private static final String SECRETO = "clave-de-prueba-de-al-menos-32-bytes-ok!";
    private static final Set<String> ROLES = Set.of("CLIENTE", "BARISTA", "CAJERO", "SUPERVISOR", "ADMIN");
    private static final Set<String> PERSONAL = Set.of("BARISTA", "CAJERO", "SUPERVISOR", "ADMIN");
    private static final Set<String> JEFES = Set.of("SUPERVISOR", "ADMIN");
    private static final Set<String> CLIENTE = Set.of("CLIENTE");
    private static final Set<String> ADMIN = Set.of("ADMIN");

    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired TokenBlacklistService revocados;
    @Autowired InvalidacionSesionService invalidaciones;
    @MockitoBean VigenciaCuenta vigenciaCuenta;

    @BeforeEach
    void cuentasVigentes() {
        when(vigenciaCuenta.vigente(any(), any())).thenReturn(true);
    }

    /** Una fila de la matriz: método, ruta y qué roles pasan (null = también el anónimo). */
    private record Ruta(HttpMethod metodo, String ruta, Set<String> roles, boolean publica) {
        static Ruta publica(HttpMethod m, String ruta) {
            return new Ruta(m, ruta, ROLES, true);
        }

        static Ruta paraRoles(HttpMethod m, String ruta, Set<String> roles) {
            return new Ruta(m, ruta, roles, false);
        }
    }

    private static List<Ruta> rutas() {
        List<Ruta> r = new ArrayList<>();
        // ---- públicas ----
        r.add(Ruta.publica(HttpMethod.GET, "/api/menu"));
        r.add(Ruta.publica(HttpMethod.GET, "/api/menu/categoria/1"));
        r.add(Ruta.publica(HttpMethod.GET, "/api/sucursales"));
        r.add(Ruta.publica(HttpMethod.POST, "/api/auth/login"));
        r.add(Ruta.publica(HttpMethod.POST, "/api/auth/registro"));
        r.add(Ruta.publica(HttpMethod.POST, "/api/pagos/stripe/webhook")); // firma propia de Stripe
        // ---- cualquier sesión ----
        r.add(Ruta.paraRoles(HttpMethod.POST, "/api/auth/logout", ROLES));
        r.add(Ruta.paraRoles(HttpMethod.PUT, "/api/auth/password", ROLES));
        // ---- solo CLIENTE ----
        for (String[] c : new String[][]{
                {"GET", "/api/clientes/me"}, {"PUT", "/api/clientes/me"},
                {"POST", "/api/pedidos"}, {"GET", "/api/pedidos"}, {"GET", "/api/pedidos/historial"},
                {"GET", "/api/pedidos/1"}, {"POST", "/api/pedidos/1/pago"},
                {"POST", "/api/pedidos/1/pago/stripe"}, {"POST", "/api/pedidos/1/pago/confirmar"}}) {
            r.add(Ruta.paraRoles(HttpMethod.valueOf(c[0]), c[1], CLIENTE));
        }
        // ---- personal (cualquier rol interno) ----
        for (String[] c : new String[][]{
                {"GET", "/api/interno/me"}, {"GET", "/api/interno/pedidos"},
                {"PUT", "/api/interno/pedidos/1/estado"}, {"POST", "/api/interno/pedidos/entregar"},
                {"POST", "/api/interno/pedidos/mostrador"}, {"GET", "/api/interno/turnos/mios"}}) {
            r.add(Ruta.paraRoles(HttpMethod.valueOf(c[0]), c[1], PERSONAL));
        }
        // ---- SUPERVISOR y ADMIN ----
        for (String[] c : new String[][]{
                {"GET", "/api/interno/metricas"}, {"GET", "/api/interno/trabajadores"},
                {"POST", "/api/interno/turnos"}}) {
            r.add(Ruta.paraRoles(HttpMethod.valueOf(c[0]), c[1], JEFES));
        }
        // ---- solo ADMIN ----
        for (String[] c : new String[][]{
                {"POST", "/api/interno/trabajadores"},
                {"GET", "/api/interno/productos"}, {"POST", "/api/interno/productos"},
                {"PUT", "/api/interno/productos/1"},
                {"GET", "/api/interno/categorias"}, {"POST", "/api/interno/categorias"},
                {"POST", "/api/interno/imagenes"}}) {
            r.add(Ruta.paraRoles(HttpMethod.valueOf(c[0]), c[1], ADMIN));
        }
        // ---- rutas que no existen o que no son de la API: solo con sesión ----
        r.add(Ruta.paraRoles(HttpMethod.GET, "/api/no-existe", ROLES));
        r.add(Ruta.paraRoles(HttpMethod.GET, "/actuator/health", ROLES));
        r.add(Ruta.paraRoles(HttpMethod.GET, "/swagger-ui/index.html", ROLES));
        r.add(Ruta.paraRoles(HttpMethod.GET, "/v3/api-docs", ROLES));
        return r;
    }

    private int estado(Ruta ruta, String rol) throws Exception {
        var peticion = request(ruta.metodo(), ruta.ruta()).contentType("application/json").content("{}");
        if (rol != null) {
            peticion.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt.generarToken("alguien@ejemplo.com", rol));
        }
        return mvc.perform(peticion).andReturn().getResponse().getStatus();
    }

    @Test
    void cadaRutaSoloDejaPasarALosRolesPrevistos() throws Exception {
        List<String> fallos = new ArrayList<>();
        for (Ruta ruta : rutas()) {
            // anónimo
            int anonimo = estado(ruta, null);
            if (ruta.publica() ? (anonimo == 401 || anonimo == 403) : anonimo != 401) {
                fallos.add("ANONIMO " + ruta.metodo() + " " + ruta.ruta() + " -> " + anonimo);
            }
            // cada rol
            for (String rol : ROLES) {
                int estado = estado(ruta, rol);
                boolean deberiaPasar = ruta.roles().contains(rol);
                boolean pasa = estado != 401 && estado != 403;
                if (pasa != deberiaPasar) {
                    fallos.add(rol + " " + ruta.metodo() + " " + ruta.ruta() + " -> " + estado
                            + (deberiaPasar ? " (debía pasar)" : " (debía rechazarse con 403)"));
                } else if (!deberiaPasar && estado != 403) {
                    fallos.add(rol + " " + ruta.metodo() + " " + ruta.ruta() + " -> " + estado + " (debía ser 403)");
                }
            }
        }
        assertThat(fallos).as("rutas con la autorización equivocada").isEmpty();
    }

    // ------------------------- escalada y tokens falsificados -------------------------

    private SecretKey llave() {
        return Keys.hmacShaKeyFor(SECRETO.getBytes(StandardCharsets.UTF_8));
    }

    private io.jsonwebtoken.JwtBuilder tokenBase(String rol, long emitidoHaceMs) {
        long ahora = System.currentTimeMillis();
        return Jwts.builder().id("t-" + System.nanoTime()).issuer(JwtService.EMISOR)
                .audience().add(JwtService.AUDIENCIA).and()
                .subject("ana@ejemplo.com").claim("rol", rol)
                .issuedAt(new Date(ahora - emitidoHaceMs)).expiration(new Date(ahora + 600_000));
    }

    private int get(String ruta, String token) throws Exception {
        var req = request(HttpMethod.GET, ruta);
        if (token != null) {
            req.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mvc.perform(req).andReturn().getResponse().getStatus();
    }

    @Test
    void unTokenFirmadoConOtraLlaveNoDaAccesoNiConRolDeAdmin() throws Exception {
        SecretKey otra = Keys.hmacShaKeyFor("otra-clave-distinta-de-mas-de-32-bytes-xyz".getBytes(StandardCharsets.UTF_8));

        assertThat(get("/api/interno/productos", tokenBase("ADMIN", 0).signWith(otra).compact())).isEqualTo(401);
    }

    @Test
    void unTokenSinFirmaOConRolInventadoNoDaAcceso() throws Exception {
        assertThat(get("/api/interno/productos", tokenBase("ADMIN", 0).compact())).as("alg=none").isEqualTo(401);
        assertThat(get("/api/interno/productos", tokenBase("DUENO", 0).signWith(llave()).compact()))
                .as("rol que no existe").isEqualTo(401);
    }

    @Test
    void elTokenBienFirmadoDeUnClienteNoLlegaAlPanelInterno() throws Exception {
        String token = tokenBase("CLIENTE", 0).signWith(llave()).compact();

        assertThat(get("/api/interno/pedidos", token)).isEqualTo(403);
        assertThat(get("/api/interno/productos", token)).isEqualTo(403);
        assertThat(get("/api/pedidos", token)).isEqualTo(200);
    }

    @Test
    void unTokenVencidoNoSirve() throws Exception {
        long ahora = System.currentTimeMillis();
        String vencido = tokenBase("CLIENTE", 0)
                .issuedAt(new Date(ahora - 7_200_000)).expiration(new Date(ahora - 3_600_000))
                .signWith(llave()).compact();

        assertThat(get("/api/pedidos", vencido)).isEqualTo(401);
    }

    @Test
    void unTokenRevocadoPorLogoutNoSirve() throws Exception {
        String token = jwt.generarToken("ana@ejemplo.com", "CLIENTE");
        assertThat(get("/api/pedidos", token)).isEqualTo(200);

        var claims = jwt.validar(token);
        revocados.revocar(claims.getId(), claims.getExpiration().toInstant());

        assertThat(get("/api/pedidos", token)).isEqualTo(401);
    }

    @Test
    void unaSesionInvalidadaPorCambioDeContrasenaNoSirve() throws Exception {
        String viejo = tokenBase("CLIENTE", 30_000).signWith(llave()).compact();
        assertThat(get("/api/pedidos", viejo)).isEqualTo(200);

        invalidaciones.invalidarSesionesDe("ana@ejemplo.com");

        assertThat(get("/api/pedidos", viejo)).isEqualTo(401);
    }

    @Test
    void unaCuentaDadaDeBajaOConOtroRolPierdeElAccesoAunqueSuTokenSigaVigente() throws Exception {
        String token = jwt.generarToken("luis@cafe.com", "ADMIN");
        assertThat(get("/api/interno/productos", token)).isEqualTo(200);

        when(vigenciaCuenta.vigente("luis@cafe.com", "ADMIN")).thenReturn(false);

        assertThat(get("/api/interno/productos", token)).isEqualTo(401);
    }
}
