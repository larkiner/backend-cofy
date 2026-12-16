package com.cafeteria.api.pedido.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CrearPedidoInvitadoRequest(
        @NotNull @Positive(message = "La sucursal no es válida") Long sucursalId,
        @NotEmpty
        @Size(max = 50, message = "Un pedido admite como máximo 50 productos distintos")
        @Valid List<ItemPedidoRequest> items,
        @NotNull @Valid ContactoInvitadoRequest contacto
) {
}
