package com.cafeteria.api.auth;

/**
 * ¿La cuenta de un token sigue siendo válida HOY? El JWT es sin estado y vive hasta
 * 24 h: sin esta comprobación un trabajador pasado a INACTIVO, borrado o con otro rol
 * conservaría el acceso y el rol de cuando inició sesión (hallazgo SES-04).
 */
@FunctionalInterface
public interface VigenciaCuenta {

    /**
     * @param email email del token (subject)
     * @param rol   rol del token
     * @return {@code true} si la cuenta existe, está ACTIVA y su rol actual es {@code rol}
     */
    boolean vigente(String email, String rol);
}
