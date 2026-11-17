package com.cafeteria.api.auth;

/**
 * Control de intentos fallidos de login por cuenta. Hoy lo implementa
 * {@link IntentosLoginService} en memoria; es intercambiable por un almacén
 * compartido sin tocar a {@code SesionService}.
 */
public interface ControlIntentosLogin {

    /** ¿La cuenta está bloqueada ahora mismo? Se consulta ANTES de verificar la contraseña. */
    boolean bloqueado(String email);

    /** Anota un fallo de contraseña (existiera o no la cuenta). */
    void registrarFallo(String email);

    /** Login correcto: se olvidan los fallos previos de esa cuenta. */
    void limpiar(String email);
}
