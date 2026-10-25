package com.cafeteria.api.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Los topes de longitud acotan el trabajo de la API ante cuerpos enormes. El de
 * la contraseña es de 72 caracteres; el límite real de bcrypt (72 BYTES) se
 * comprueba además en {@code CredencialService}, porque con caracteres
 * multibyte 72 caracteres pueden superar 72 bytes.
 */
public record LoginRequest(
        @NotBlank @Email
        @Size(max = 150, message = "El email no puede superar los 150 caracteres")
        String email,

        @NotBlank
        @Size(max = 72, message = "La contraseña no puede superar los 72 caracteres")
        String password
) {
}
