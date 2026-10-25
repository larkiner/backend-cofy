package com.cafeteria.api.interno.producto.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record ProductoRequest(
        @NotBlank @Size(max = 100) String nombre,
        @Size(max = 300) String descripcion,

        // PRODUCTOS.PRECIO es NUMBER(10,2): hasta 8 enteros y 2 decimales.
        @NotNull @Positive
        @DecimalMax(value = "10000000", message = "El precio no puede superar 10.000.000")
        @Digits(integer = 8, fraction = 2, message = "El precio admite hasta 8 enteros y 2 decimales")
        BigDecimal precio,

        @NotNull @Positive(message = "La categoría no es válida") Long categoriaId,

        @Pattern(regexp = "S|N", message = "disponible debe ser 'S' o 'N'")
        String disponible,

        // Vacío/null (sin foto), una URL https:// (Supabase Storage) o una ruta propia
        // del frontend (/img/menu/espresso.jpg, que usan los productos del seed). Nunca
        // javascript:, data: ni http://, ni "//host" (relativa al protocolo).
        @Size(max = 300)
        @Pattern(regexp = "|https://[^\\s<>\"']+|/(?!/)[A-Za-z0-9._~%/-]+|img/[A-Za-z0-9._~%/-]+",
                 message = "La imagen debe ser una URL https:// o una ruta del sitio")
        String imagenUrl
) {
}
