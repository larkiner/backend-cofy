package com.cafeteria.api.pedido.dto;

import java.math.BigDecimal;

/**
 * Respuesta al crear un pedido de invitado. tokenInvitado se devuelve
 * UNA sola vez: el frontend debe enviarlo en el header X-Pedido-Token
 * para pagar y consultar ese pedido.
 */
public record PedidoInvitadoCreadoResponse(
        Long pedidoId,
        BigDecimal total,
        String estado,
        String tokenInvitado
) {
}
