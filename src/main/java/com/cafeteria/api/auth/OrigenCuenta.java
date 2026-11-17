package com.cafeteria.api.auth;

import java.util.Optional;

/**
 * Un origen de cuentas autenticables (clientes, personal…). Cada tipo de
 * cuenta implementa esta interfaz y se registra como bean: para soportar un
 * tercer tipo basta con añadir otra implementación, sin modificar
 * {@link CredencialService} ni {@link PasswordService} (Abierto/Cerrado).
 *
 * Cada origen tiene un {@link #identificador()} único y marca con él las
 * {@link Credenciales} que produce. Así, al guardar un cambio, la cuenta vuelve
 * siempre al origen del que salió, sin importar su rol ni el orden de búsqueda
 * (que fija {@code @Order} en cada implementación).
 */
public interface OrigenCuenta {

    /** Identificador estable y único de este origen (p. ej. {@code "cliente"}). */
    String identificador();

    /** ¿Existe ya una cuenta de este origen con ese email? */
    boolean existePorEmail(String email);

    /**
     * ¿Hay en este origen una cuenta {@code parteLocal+etiqueta@dominio}? Sirve para
     * que {@code ana@x.com} no pueda registrarse si ya existe {@code ana+tienda@x.com}
     * (y al revés). Por defecto no hay alias.
     */
    default boolean existeConEtiqueta(String parteLocal, String dominioConArroba) {
        return false;
    }

    /** Busca la cuenta de este origen por email; las credenciales llevan {@link #identificador()}. */
    Optional<Credenciales> buscarPorEmail(String email);

    /** ¿Estas credenciales salieron de este origen? */
    default boolean atiende(Credenciales credenciales) {
        return identificador().equals(credenciales.origen());
    }

    /** Guarda el nuevo hash de contraseña de una cuenta de este origen. */
    void actualizarPasswordHash(Credenciales credenciales, String nuevoHash);
}
