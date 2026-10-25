package com.cafeteria.api.auth;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Politica minima de robustez de contrasenas, complementaria a la
 * restriccion de longitud (8-72) que ya validan los DTO. Rechaza los
 * patrones triviales que la longitud por si sola no cubre: contrasenas
 * solo numericas, un unico caracter repetido, secuencias obvias y las
 * mas comunes de las filtraciones publicas.
 *
 * Tambien rechaza las que superan el limite de bcrypt: 72 BYTES (no
 * caracteres). Con caracteres multibyte (tildes, emojis) una contrasena de
 * 72 caracteres o menos puede pasar la validacion de longitud del DTO y aun
 * asi hacer que bcrypt lance IllegalArgumentException (un 500).
 *
 * Se aplica en el alta de cuentas ({@link RegistroService}), en el cambio
 * de contrasena ({@link PasswordService}) y en el alta de personal
 * (TrabajadorAdminService, de ahi que sea publica).
 */
public final class PoliticaPassword {

    /** Limite de bcrypt, en bytes UTF-8. */
    public static final int MAX_BYTES = 72;

    /** Muestra de contrasenas muy comunes (en minusculas). */
    private static final Set<String> COMUNES = Set.of(
            "password", "contrasena", "contraseña", "12345678", "123456789",
            "1234567890", "qwertyui", "qwerty123", "password1", "password123",
            "admin123", "iloveyou", "welcome1", "cafeteria", "aravica",
            "arabica", "coffee123", "changeme", "cambia-esto");

    private PoliticaPassword() {
    }

    /** ¿La contrasena cabe en los 72 bytes UTF-8 que admite bcrypt? */
    public static boolean cabeEnBcrypt(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= MAX_BYTES;
    }

    /** Lanza 400 si la contrasena no cumple la politica minima. */
    public static void validar(String password) {
        if (!cabeEnBcrypt(password)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "La contraseña no puede superar los 72 bytes (las tildes y símbolos "
                            + "ocupan más de uno); usa una más corta");
        }
        String normal = password.toLowerCase();

        if (COMUNES.contains(normal)) {
            throw debil();
        }
        if (password.chars().allMatch(Character::isDigit)) {
            throw debil();
        }
        if (password.chars().distinct().count() <= 2) {
            throw debil(); // p. ej. "aaaaaaaa" o "abababab"
        }
        if (esSecuencia(normal)) {
            throw debil(); // p. ej. "abcdefgh", "87654321"
        }
    }

    /** Detecta secuencias estrictamente ascendentes o descendentes de a 1. */
    private static boolean esSecuencia(String s) {
        boolean asc = true, desc = true;
        for (int i = 1; i < s.length(); i++) {
            int diff = s.charAt(i) - s.charAt(i - 1);
            if (diff != 1) {
                asc = false;
            }
            if (diff != -1) {
                desc = false;
            }
        }
        return asc || desc;
    }

    private static ResponseStatusException debil() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "La contraseña es demasiado débil o común; elige una menos predecible");
    }
}
