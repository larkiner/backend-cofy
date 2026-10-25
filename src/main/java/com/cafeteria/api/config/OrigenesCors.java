package com.cafeteria.api.config;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Validación de {@code app.cors.allowed-origins} al arrancar: un origen mal
 * escrito no debe quedar silenciosamente inútil (o, peor, demasiado abierto).
 * Un origen es exactamente {@code esquema://host[:puerto]}: sin ruta, sin barra
 * final, sin comodines.
 */
final class OrigenesCors {

    private static final Pattern ORIGEN = Pattern.compile("https?://[^/\\s?#*]+");

    private OrigenesCors() {
    }

    /**
     * Recorta espacios, ignora vacíos y devuelve los orígenes limpios.
     *
     * @throws IllegalStateException si algún origen es "*", no empieza por http:// o
     *         https://, trae ruta o barra final, o tiene comodines
     */
    static List<String> validar(List<String> configurados) {
        List<String> limpios = new ArrayList<>();
        if (configurados == null) {
            return limpios;
        }
        for (String bruto : configurados) {
            if (bruto == null || bruto.isBlank()) {
                continue;
            }
            String origen = bruto.trim();
            if (origen.contains("*")) {
                throw invalido(origen, "no se admiten comodines (*); lista cada origen completo");
            }
            if (!origen.startsWith("http://") && !origen.startsWith("https://")) {
                throw invalido(origen, "debe empezar por http:// o https://");
            }
            if (!ORIGEN.matcher(origen).matches()) {
                throw invalido(origen, "debe ser solo esquema, host y puerto opcional, "
                        + "sin ruta ni barra final (p. ej. https://app.ejemplo.com)");
            }
            limpios.add(origen);
        }
        return limpios;
    }

    private static IllegalStateException invalido(String origen, String motivo) {
        return new IllegalStateException(
                "Origen CORS no válido en app.cors.allowed-origins (CORS_ALLOWED_ORIGINS): '"
                        + origen + "': " + motivo);
    }
}
