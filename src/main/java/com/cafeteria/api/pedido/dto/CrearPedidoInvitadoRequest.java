package com.cafeteria.api.pedido.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record CrearPedidoInvitadoRequest(
        @NotNull Long sucursalId,
        @NotEmpty @Valid List<ItemPedidoRequest> items,
        @NotNull @Valid ContactoInvitadoRequest contacto
) {
}
