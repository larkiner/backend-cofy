package com.cafeteria.api.auth;

import java.util.Locale;

/**
 * Forma única de comparar correos para la unicidad de cuentas.
 *
 * <ul>
 *   <li>{@link #normalizar}: sin espacios en los extremos y en minúsculas con
 *       {@code Locale.ROOT} (con el idioma por defecto, en turco {@code "I"} no
 *       baja a {@code "i"} y dos escrituras del mismo correo serían distintas).</li>
 *   <li>{@link #canonico}: además quita la etiqueta {@code +algo} de la parte local
 *       ({@code ana+tienda@correo.com} y {@code ana@correo.com} entregan en el mismo
 *       buzón en los proveedores habituales). Se usa SOLO para comprobar si ya hay una
 *       cuenta equivalente: el correo guardado y con el que se inicia sesión es el que
 *       escribió la persona, porque en un proveedor sin soporte de {@code +} la
 *       dirección con etiqueta es la real.</li>
 * </ul>
 *
 * Los puntos de Gmail ({@code a.b@gmail.com} = {@code ab@gmail.com}) NO se tratan como
 * alias: es una regla de un solo proveedor y no se puede comprobar con un índice
 * (riesgo aceptado, ver el informe de auditoría).
 */
public final class CorreoElectronico {

    private CorreoElectronico() {
    }

    /** Recorta y pasa a minúsculas (independiente del idioma del servidor). */
    public static String normalizar(String correo) {
        return correo == null ? "" : correo.trim().toLowerCase(Locale.ROOT);
    }

    /** Parte local sin la etiqueta {@code +…}, de un correo ya normalizado. */
    public static String parteLocalCanonica(String correoNormalizado) {
        String local = parteLocal(correoNormalizado);
        int mas = local.indexOf('+');
        return mas > 0 ? local.substring(0, mas) : local;
    }

    /** Dominio (con la arroba) de un correo ya normalizado, o cadena vacía si no la tiene. */
    public static String dominioConArroba(String correoNormalizado) {
        int arroba = correoNormalizado.lastIndexOf('@');
        return arroba < 0 ? "" : correoNormalizado.substring(arroba);
    }

    /** Correo sin etiqueta {@code +…} (ya normalizado). */
    public static String canonico(String correoNormalizado) {
        return parteLocalCanonica(correoNormalizado) + dominioConArroba(correoNormalizado);
    }

    private static String parteLocal(String correoNormalizado) {
        int arroba = correoNormalizado.lastIndexOf('@');
        return arroba < 0 ? correoNormalizado : correoNormalizado.substring(0, arroba);
    }
}
