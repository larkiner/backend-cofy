package com.cafeteria.api.pedido;

import java.util.Optional;

/**
 * Estados de un pedido: los mismos valores que permite la constraint
 * {@code CK_PEDIDOS_ESTADO} de la BD. Es el único lugar que conoce los nombres
 * y las reglas de paso entre ellos; el resto del código no escribe cadenas
 * sueltas como {@code "PAGADO"}.
 *
 * Las entidades siguen guardando el estado como texto (columna VARCHAR2): este
 * enum no cambia el mapeo JPA ni el JSON de la API, solo centraliza las reglas.
 */
public enum EstadoPedido {

    PENDIENTE_PAGO,
    PAGADO,
    EN_PREPARACION,
    LISTO,
    ENTREGADO,
    CANCELADO;

    /**
     * Todos los estados como patrón de {@code @Pattern}. Las anotaciones solo
     * aceptan constantes de compilación, por eso es una cadena: una prueba
     * ({@code EstadoPedidoTests}) falla si deja de coincidir con el enum.
     */
    public static final String PATRON =
            "PENDIENTE_PAGO|PAGADO|EN_PREPARACION|LISTO|ENTREGADO|CANCELADO";

    /**
     * Estados a los que el personal puede mover un pedido desde el tablero (los
     * destinos de {@link #siguienteEnTablero()}). También cubierto por prueba.
     */
    public static final String PATRON_DESTINOS_DEL_TABLERO = "EN_PREPARACION|LISTO";

    /** Paso que el personal puede dar desde el tablero (PAGADO -> EN_PREPARACION -> LISTO). */
    public Optional<EstadoPedido> siguienteEnTablero() {
        return switch (this) {
            case PAGADO -> Optional.of(EN_PREPARACION);
            case EN_PREPARACION -> Optional.of(LISTO);
            default -> Optional.empty();
        };
    }

    /** ¿Un pedido en este estado puede entregarse al cliente? */
    public boolean sePuedeEntregar() {
        return this == PAGADO || this == EN_PREPARACION || this == LISTO;
    }

    /** ¿El texto (columna ESTADO de la BD o valor de la petición) es este estado? */
    public boolean es(String valor) {
        return name().equals(valor);
    }

    /** Estado a partir del texto de la BD; vacío si es nulo o no se reconoce. */
    public static Optional<EstadoPedido> de(String valor) {
        if (valor == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(valueOf(valor));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
