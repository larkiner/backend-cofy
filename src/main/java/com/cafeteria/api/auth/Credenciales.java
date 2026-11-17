package com.cafeteria.api.auth;

/**
 * Vista uniforme de una cuenta autenticable (cliente o personal).
 *
 * @param rol    rol que viaja en el JWT ({@code CLIENTE}, {@code BARISTA}…)
 * @param origen identificador del {@link OrigenCuenta} del que salió la cuenta;
 *               es lo único que decide a qué origen se devuelve para guardar
 *               cambios (nunca se deduce del rol)
 */
public record Credenciales(Long id, String email, String passwordHash, String estado,
                           String rol, String origen) {
}
