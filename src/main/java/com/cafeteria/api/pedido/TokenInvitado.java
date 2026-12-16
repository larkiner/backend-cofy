package com.cafeteria.api.pedido;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Token de acceso de un pedido de invitado. Como el invitado no tiene
 * JWT, este token (devuelto una sola vez al crear el pedido) es lo único
 * que le permite pagarlo y consultarlo. En la BD solo se guarda su hash
 * SHA-256: si se filtra la tabla, los tokens no sirven.
 */
public final class TokenInvitado {

    private static final SecureRandom ALEATORIO = new SecureRandom();
    private static final int BYTES_TOKEN = 32;

    private TokenInvitado() {
    }

    /** Token nuevo: 32 bytes aleatorios en Base64 URL-safe sin relleno. */
    public static String generar() {
        byte[] bytes = new byte[BYTES_TOKEN];
        ALEATORIO.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Hash SHA-256 en hexadecimal (64 caracteres), el que se guarda en PEDIDOS. */
    public static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }

    /** Compara en tiempo constante el token recibido con el hash guardado. */
    public static boolean coincide(String token, String hashGuardado) {
        if (token == null || token.isBlank() || hashGuardado == null) {
            return false;
        }
        return MessageDigest.isEqual(
                hash(token).getBytes(StandardCharsets.US_ASCII),
                hashGuardado.getBytes(StandardCharsets.US_ASCII));
    }
}
