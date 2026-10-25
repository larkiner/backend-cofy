package com.cafeteria.api.interno.pedido.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * El código lo genera el trigger TRG_PAGOS_APROBADO ("RET-" + 8 alfanuméricos
 * en mayúsculas, VARCHAR2(15)). El servicio hace trim() y toUpperCase() antes de
 * buscarlo, así que aquí se admiten minúsculas y espacios alrededor; el tope de
 * 20 caracteres deja margen a esos espacios.
 */
public record EntregaRequest(
        @NotBlank
        @Size(max = 20, message = "El código de retiro no es válido")
        @Pattern(regexp = "(?i)\\s*RET-[A-Z0-9]{8}\\s*", message = "El código de retiro no es válido")
        String codigoRetiro
) {
}
