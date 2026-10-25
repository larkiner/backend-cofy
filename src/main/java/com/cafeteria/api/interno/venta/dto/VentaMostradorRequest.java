package com.cafeteria.api.interno.venta.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record VentaMostradorRequest(
        @NotEmpty
        @Size(max = 50, message = "Una venta admite como máximo 50 productos distintos")
        @Valid List<ItemVentaRequest> items,

        @NotBlank
        @Pattern(regexp = "TARJETA|PSE|NEQUI|DAVIPLATA|EFECTIVO",
                 message = "Método de pago no válido")
        String metodoPago
) {
}
