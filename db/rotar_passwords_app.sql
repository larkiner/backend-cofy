-- ============================================================
-- Rotacion de contrasenas de los usuarios Oracle de la aplicacion.
--
-- Sincroniza las credenciales de la BD con las de api/secrets.properties
-- (o las variables de entorno DB_CLIENTE_PASSWORD / DB_EMPLEADO_PASSWORD
-- en produccion). Ejecutar como un usuario con privilegio ALTER USER
-- (p. ej. SYSTEM) sobre XEPDB1, y luego reiniciar la API.
--
--   sqlplus system/<pwd>@//localhost:1521/XEPDB1 @db/rotar_passwords_app.sql <clave_cliente> <clave_empleado>
--
-- Las contrasenas se pasan como PARAMETROS (&1 y &2): NUNCA se escriben en este
-- archivo (el repositorio es publico; hallazgo SEG-01). Deben coincidir EXACTAMENTE
-- con DB_CLIENTE_PASSWORD y DB_EMPLEADO_PASSWORD (secrets.properties o .env); genera
-- dos claves aleatorias distintas (p. ej. `openssl rand -base64 24`). Si la clave trae
-- caracteres especiales de SQL*Plus, ejecuta antes SET DEFINE OFF y pegalas a mano.
-- ============================================================

SET VERIFY OFF

-- Oracle XE 21c es MULTITENANT: SYSTEM entra por defecto al CDB root
-- (CDB$ROOT), donde estos usuarios NO existen (ORA-01918). Los usuarios de
-- la app viven en el PDB XEPDB1, asi que lo PRIMERO es cambiarse a el.
-- (Si te conectaste directo al servicio .../XEPDB1, esta linea es inocua.)
ALTER SESSION SET CONTAINER = XEPDB1;   -- ajustar si tu PDB tiene otro nombre

ALTER USER CAFETERIA_CLIENTE_APP  IDENTIFIED BY "&1";
ALTER USER CAFETERIA_EMPLEADO_APP IDENTIFIED BY "&2";

-- Si los usuarios estaban EXPIRED/LOCKED tras crearse, desbloquear:
-- ALTER USER CAFETERIA_CLIENTE_APP  ACCOUNT UNLOCK;
-- ALTER USER CAFETERIA_EMPLEADO_APP ACCOUNT UNLOCK;

COMMIT;
