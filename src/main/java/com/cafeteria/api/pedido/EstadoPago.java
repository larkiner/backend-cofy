package com.cafeteria.api.pedido;

/**
 * Estados de un pago: los mismos valores que permite la constraint
 * {@code CK_PAGOS_ESTADO} de la BD. Al pasar a APROBADO, el trigger
 * {@code TRG_PAGOS_APROBADO} genera el código de retiro y deja el pedido en
 * PAGADO. Igual que {@link EstadoPedido}, no cambia el mapeo JPA: las entidades
 * guardan el texto.
 */
public enum EstadoPago {

    PENDIENTE,
    APROBADO,
    RECHAZADO;

    /** ¿El texto (columna ESTADO de la BD) es este estado? */
    public boolean es(String valor) {
        return name().equals(valor);
    }
}
