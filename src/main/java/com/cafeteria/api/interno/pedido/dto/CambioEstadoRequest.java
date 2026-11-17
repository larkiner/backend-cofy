package com.cafeteria.api.interno.pedido.dto;

import com.cafeteria.api.pedido.EstadoPedido;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record CambioEstadoRequest(
        @NotBlank
        @Pattern(regexp = EstadoPedido.PATRON_DESTINOS_DEL_TABLERO,
                 message = "Solo se permite cambiar a EN_PREPARACION o LISTO")
        String estado
) {
}
