package com.cafeteria.api.config;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Validación de app.cors.allowed-origins al arrancar. */
class OrigenesCorsTests {

    @Test
    void aceptaOrigenesValidosRecortandoEspaciosEIgnorandoVacios() {
        List<String> limpios = OrigenesCors.validar(
                Arrays.asList(" https://app.ejemplo.com ", "", "  ", "http://localhost:4200", null));

        assertThat(limpios).containsExactly("https://app.ejemplo.com", "http://localhost:4200");
    }

    @Test
    void rechazaElComodin() {
        assertThatThrownBy(() -> OrigenesCors.validar(List.of("*")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("comodines");
        assertThatThrownBy(() -> OrigenesCors.validar(List.of("https://*.vercel.app")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rechazaOrigenesSinEsquemaHttpOHttps() {
        assertThatThrownBy(() -> OrigenesCors.validar(List.of("app.ejemplo.com")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("http://");
        assertThatThrownBy(() -> OrigenesCors.validar(List.of("ftp://app.ejemplo.com")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rechazaRutaYBarraFinal() {
        assertThatThrownBy(() -> OrigenesCors.validar(List.of("https://app.ejemplo.com/")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("sin ruta");
        assertThatThrownBy(() -> OrigenesCors.validar(List.of("https://app.ejemplo.com/app")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void unOrigenInvalidoEntreVariosHaceFallarTodo() {
        assertThatThrownBy(() -> OrigenesCors.validar(List.of("https://ok.com", "https://mal.com/")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("https://mal.com/");
    }
}
