package com.cafeteria.api.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Genera y valida los tokens JWT que identifican al usuario autenticado
 * (cliente o personal).
 *
 * Endurecimiento (auditoría de seguridad 2026-11-16):
 *  - El secreto debe tener al menos 32 bytes y no ser un valor de plantilla
 *    ({@code genera-un-secreto…}, {@code cambia-esto…}): la API no arranca si no.
 *  - La vida del token debe ser positiva y de 7 días como máximo.
 *  - Solo se firma/acepta HMAC con esa clave (nunca {@code alg=none} ni claves públicas).
 *  - El token lleva y exige emisor ({@code iss}) y audiencia ({@code aud}) propios, para
 *    que un JWT firmado con la misma clave por otra aplicación no sirva aquí (SES-06).
 *  - Se exigen {@code jti}, {@code sub}, {@code iat}, {@code exp} y un {@code rol}
 *    conocido; un token sin ellos se rechaza aunque la firma sea válida.
 */
@Service
public class JwtService {

    /** Quién emite y para quién: un token de otra aplicación con la misma clave no vale. */
    public static final String EMISOR = "cafeteria-api";
    public static final String AUDIENCIA = "cafeteria-web";

    /** Roles que la API conoce (los mismos de {@code SecurityConfig}). */
    public static final Set<String> ROLES_VALIDOS =
            Set.of("CLIENTE", "BARISTA", "CAJERO", "SUPERVISOR", "ADMIN");

    private static final int MIN_BYTES_SECRETO = 32;
    private static final Duration VIDA_MAXIMA = Duration.ofDays(7);
    private static final String[] PREFIJOS_DE_PLANTILLA =
            {"genera-un-secreto", "cambia-esto", "changeme", "reemplaza", "pega-aqui"};

    private final SecretKey key;
    private final long expirationMs;

    public JwtService(@Value("${app.jwt.secret}") String secret,
                      @Value("${app.jwt.expiration-ms}") long expirationMs) {
        validarSecreto(secret);
        if (expirationMs <= 0 || expirationMs > VIDA_MAXIMA.toMillis()) {
            throw new IllegalStateException(
                    "app.jwt.expiration-ms (JWT_EXPIRATION_MS) debe estar entre 1 ms y 7 días");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationMs = expirationMs;
    }

    private static void validarSecreto(String secret) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_BYTES_SECRETO) {
            throw new IllegalStateException(
                    "El secreto JWT (JWT_SECRET) debe tener al menos " + MIN_BYTES_SECRETO + " bytes");
        }
        String normal = secret.trim().toLowerCase(Locale.ROOT);
        for (String prefijo : PREFIJOS_DE_PLANTILLA) {
            if (normal.startsWith(prefijo)) {
                throw new IllegalStateException(
                        "El secreto JWT (JWT_SECRET) es el valor de la plantilla: genera uno aleatorio propio");
            }
        }
    }

    public String generarToken(String email, String rol) {
        if (rol == null || !ROLES_VALIDOS.contains(rol)) {
            throw new IllegalArgumentException("Rol desconocido: no se emite el token");
        }
        Date ahora = new Date();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer(EMISOR)
                .audience().add(AUDIENCIA).and()
                .subject(email)
                .claim("rol", rol)
                .issuedAt(ahora)
                .expiration(new Date(ahora.getTime() + expirationMs))
                .signWith(key)
                .compact();
    }

    /** Valida firma, expiración, emisor, audiencia y claims obligatorios; lanza JwtException si no sirve. */
    public Claims validar(String token) {
        Claims claims = Jwts.parser()
                .verifyWith(key)
                .requireIssuer(EMISOR)
                .requireAudience(AUDIENCIA)
                .build()
                .parseSignedClaims(token)
                .getPayload();

        if (vacio(claims.getId()) || vacio(claims.getSubject())
                || claims.getIssuedAt() == null || claims.getExpiration() == null) {
            throw new JwtException("Token sin los claims obligatorios");
        }
        String rol = claims.get("rol", String.class);
        if (rol == null || !ROLES_VALIDOS.contains(rol)) {
            throw new JwtException("Token con un rol desconocido");
        }
        return claims;
    }

    private static boolean vacio(String valor) {
        return valor == null || valor.isBlank();
    }
}
