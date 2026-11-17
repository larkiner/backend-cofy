package com.cafeteria.api.auth;

import java.time.Instant;

/**
 * Almacén de tokens revocados (logout). Hoy lo implementa
 * {@link TokenBlacklistService} en memoria; con varias instancias se
 * sustituye por una implementación con almacén compartido sin tocar a
 * {@code SesionService} ni a {@code JwtAuthFilter}.
 */
public interface RevocacionTokens {

    /** Marca el token (por su jti) como revocado hasta su expiración natural. */
    void revocar(String jti, Instant expiracion);

    boolean estaRevocado(String jti);
}
