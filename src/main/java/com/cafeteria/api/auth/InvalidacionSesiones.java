package com.cafeteria.api.auth;

import java.util.Date;

/**
 * Invalidación en bloque de las sesiones de un usuario (p. ej. al cambiar la
 * contraseña). Hoy la implementa {@link InvalidacionSesionService} en memoria;
 * es intercambiable por un almacén compartido sin tocar a sus consumidores.
 */
public interface InvalidacionSesiones {

    /** Marca inválido todo token del usuario emitido hasta este momento. */
    void invalidarSesionesDe(String email);

    /** ¿El token (por su 'issued at') es anterior a la última invalidación? */
    boolean tokenInvalidado(String email, Date emitidoEn);
}
