package com.cafeteria.api.pedido;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Abstracción del cobro en línea con tarjeta (Inversión de Dependencias).
 *
 * {@link PagoPedidoService} depende de esta interfaz, no de un proveedor. Hoy la
 * implementa {@code StripePaymentService}; la aprobación final del cobro llega
 * después por webhook de la pasarela.
 *
 * El contrato es solo hablar con la pasarela: las reglas del negocio (el pedido
 * es del cliente, está pendiente de pago, no tiene ya un pago, guardar el
 * {@code Pago}) viven en {@link PagoPedidoService}, así otro proveedor no tiene
 * que repetirlas.
 */
public interface PasarelaCobroOnline {

    /**
     * Comprueba que la pasarela esté lista para usarse (p. ej. con su clave
     * configurada). No toca la red.
     *
     * @throws org.springframework.web.server.ResponseStatusException 503 si no lo está.
     */
    void verificarDisponible();

    /**
     * Crea el cobro del pedido en la pasarela. Debe ser idempotente por pedido
     * (dos llamadas seguidas no cobran dos veces).
     *
     * @throws org.springframework.web.server.ResponseStatusException si el monto no
     *         es válido para la pasarela o esta no responde.
     */
    CobroOnline crearCobro(Long pedidoId, BigDecimal total, String emailCliente);

    /**
     * Recupera un cobro ya creado a partir de su referencia.
     *
     * @return el cobro, o vacío si la referencia no es de esta pasarela (p. ej.
     *         un pago registrado por otro medio) y por tanto no se puede reutilizar
     */
    Optional<CobroOnline> recuperarCobro(String referencia);
}
