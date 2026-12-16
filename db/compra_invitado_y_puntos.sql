-- ============================================================
-- COMPRA SIN REGISTRO (invitado) + PUNTOS PARA CLIENTES CON CUENTA
--
-- Acompaña a la rama feature/compra-sin-registro. Ejecutar UNA vez,
-- ANTES de desplegar esa versión de la API, como el DUEÑO del esquema
-- (CAFETERIA_APP) o un DBA.
--
-- Qué hace:
--   1. PEDIDOS: columnas de contacto del invitado, el hash de su token
--      de acceso y los puntos que ganó cada pedido.
--      CLIENTE_ID ya es NULL-able (las ventas de mostrador lo dejan NULL).
--   2. CLIENTES: saldo de PUNTOS.
--   3. TRG_PEDIDOS_PUNTOS: al pasar un pedido a PAGADO, si tiene
--      CLIENTE_ID (compra con sesión iniciada), suma 1 punto por cada
--      $1.000 del total. Los pedidos de invitado y de mostrador no suman.
--      Cubre todos los caminos de pago (pasarela simulada, webhook de
--      Stripe) porque el paso a PAGADO lo hace TRG_PAGOS_APROBADO.
--   4. Dos vistas nuevas (no se toca ninguna vista existente):
--      - VW_CLIENTE_PUNTOS: saldo de puntos del cliente.
--      - VW_PEDIDO_INVITADO_ACCESO: hash del token de cada pedido de
--        invitado, para validar el acceso sin SELECT a la tabla base.
-- ============================================================

-- 1. PEDIDOS ---------------------------------------------------
ALTER TABLE CAFETERIA_APP.PEDIDOS ADD (
    INVITADO_NOMBRE      VARCHAR2(100),
    INVITADO_EMAIL       VARCHAR2(150),
    INVITADO_TELEFONO    VARCHAR2(10),
    TOKEN_INVITADO_HASH  VARCHAR2(64),
    PUNTOS_GANADOS       NUMBER(10)
);

-- 2. CLIENTES --------------------------------------------------
ALTER TABLE CAFETERIA_APP.CLIENTES ADD (
    PUNTOS NUMBER(10) DEFAULT 0 NOT NULL
);

-- 3. Acumulación de puntos --------------------------------------
-- PUNTOS_GANADOS IS NULL hace el trigger idempotente: un pedido suma
-- puntos una sola vez aunque su estado se vuelva a escribir.
CREATE OR REPLACE TRIGGER CAFETERIA_APP.TRG_PEDIDOS_PUNTOS
BEFORE UPDATE OF ESTADO ON CAFETERIA_APP.PEDIDOS
FOR EACH ROW
WHEN (NEW.ESTADO = 'PAGADO'
      AND NVL(OLD.ESTADO, '-') <> 'PAGADO'
      AND NEW.CLIENTE_ID IS NOT NULL
      AND OLD.PUNTOS_GANADOS IS NULL)
BEGIN
    :NEW.PUNTOS_GANADOS := TRUNC(:NEW.TOTAL / 1000);
    IF :NEW.PUNTOS_GANADOS > 0 THEN
        UPDATE CAFETERIA_APP.CLIENTES
           SET PUNTOS = PUNTOS + :NEW.PUNTOS_GANADOS
         WHERE ID = :NEW.CLIENTE_ID;
    END IF;
END;
/

-- 4. Vistas nuevas ----------------------------------------------
CREATE OR REPLACE VIEW CAFETERIA_APP.VW_CLIENTE_PUNTOS AS
    SELECT ID, EMAIL, PUNTOS
      FROM CAFETERIA_APP.CLIENTES;

CREATE OR REPLACE VIEW CAFETERIA_APP.VW_PEDIDO_INVITADO_ACCESO AS
    SELECT ID AS PEDIDO_ID,
           TOKEN_INVITADO_HASH,
           INVITADO_EMAIL
      FROM CAFETERIA_APP.PEDIDOS
     WHERE CLIENTE_ID IS NULL
       AND TOKEN_INVITADO_HASH IS NOT NULL;

GRANT SELECT ON CAFETERIA_APP.VW_CLIENTE_PUNTOS TO ROL_CLIENTE;
GRANT SELECT ON CAFETERIA_APP.VW_PEDIDO_INVITADO_ACCESO TO ROL_CLIENTE;

-- Si en tu instalación los permisos van directo al usuario de la app:
-- GRANT SELECT ON CAFETERIA_APP.VW_CLIENTE_PUNTOS TO CAFETERIA_CLIENTE_APP;
-- GRANT SELECT ON CAFETERIA_APP.VW_PEDIDO_INVITADO_ACCESO TO CAFETERIA_CLIENTE_APP;

-- 5. INSERT de las columnas nuevas --------------------------------
-- Si ROL_CLIENTE tiene INSERT sobre PEDIDOS a nivel de TABLA, cubre las
-- columnas nuevas y no hay que hacer nada. Si el INSERT es POR COLUMNAS,
-- esta consulta lo muestra (filas con PRIVILEGE = 'INSERT'):
--   SELECT grantee, privilege, column_name
--   FROM   dba_col_privs
--   WHERE  table_name = 'PEDIDOS' AND grantee = 'ROL_CLIENTE';
-- y en ese caso hay que añadir:
-- GRANT INSERT (INVITADO_NOMBRE, INVITADO_EMAIL, INVITADO_TELEFONO,
--               TOKEN_INVITADO_HASH) ON CAFETERIA_APP.PEDIDOS TO ROL_CLIENTE;

-- Verificación rápida:
--   SELECT * FROM CAFETERIA_APP.VW_CLIENTE_PUNTOS WHERE ROWNUM <= 5;
--   SELECT trigger_name, status FROM all_triggers
--   WHERE  owner = 'CAFETERIA_APP' AND trigger_name = 'TRG_PEDIDOS_PUNTOS';

-- Nota: los pedidos pagados ANTES de este script no suman puntos
-- retroactivos. Si se quiere, se puede hacer una carga inicial aparte.
