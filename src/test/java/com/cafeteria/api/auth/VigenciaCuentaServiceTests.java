package com.cafeteria.api.auth;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SES-04: una cuenta desactivada, borrada o con otro rol pierde el acceso en unos
 * segundos aunque su JWT siga sin vencer. Sin Oracle.
 */
class VigenciaCuentaServiceTests {

    private static final class RelojManual extends Clock {
        private Instant ahora = Instant.parse("2026-11-16T12:00:00Z");

        void avanzar(Duration d) {
            ahora = ahora.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return ahora;
        }
    }

    private final CredencialService credenciales = mock(CredencialService.class);
    private final RelojManual reloj = new RelojManual();
    private final VigenciaCuentaService servicio =
            new VigenciaCuentaService(credenciales, Duration.ofSeconds(60), reloj);

    private static Credenciales cuenta(String estado, String rol) {
        return new Credenciales(7L, "luis@cafe.com", "hash", estado, rol, "trabajador");
    }

    @Test
    void unaCuentaActivaConElMismoRolEsVigente() {
        when(credenciales.buscarPorEmail("luis@cafe.com")).thenReturn(Optional.of(cuenta("ACTIVO", "BARISTA")));

        assertThat(servicio.vigente("luis@cafe.com", "BARISTA")).isTrue();
    }

    @Test
    void unaCuentaInactivaOBorradaNoEsVigente() {
        when(credenciales.buscarPorEmail("luis@cafe.com")).thenReturn(Optional.of(cuenta("INACTIVO", "BARISTA")));
        assertThat(servicio.vigente("luis@cafe.com", "BARISTA")).isFalse();

        when(credenciales.buscarPorEmail("fantasma@cafe.com")).thenReturn(Optional.empty());
        assertThat(servicio.vigente("fantasma@cafe.com", "CLIENTE")).isFalse();
    }

    @Test
    void siElRolCambioElTokenViejoNoSirve() {
        when(credenciales.buscarPorEmail("luis@cafe.com")).thenReturn(Optional.of(cuenta("ACTIVO", "BARISTA")));

        assertThat(servicio.vigente("luis@cafe.com", "ADMIN")).as("token con rol que ya no tiene").isFalse();
    }

    @Test
    void elResultadoSeGuardaUnosSegundosYDespuesSeVuelveAConsultar() {
        when(credenciales.buscarPorEmail("luis@cafe.com")).thenReturn(Optional.of(cuenta("ACTIVO", "BARISTA")));

        servicio.vigente("luis@cafe.com", "BARISTA");
        servicio.vigente("LUIS@cafe.com ", "BARISTA");
        verify(credenciales, times(1)).buscarPorEmail("luis@cafe.com");

        // el dueño da de baja a la persona: en cuanto vence el caché lo nota
        when(credenciales.buscarPorEmail("luis@cafe.com")).thenReturn(Optional.of(cuenta("INACTIVO", "BARISTA")));
        reloj.avanzar(Duration.ofSeconds(61));
        assertThat(servicio.vigente("luis@cafe.com", "BARISTA")).isFalse();
    }

    @Test
    void siLaBaseFallaSeDejaPasarElTokenPeroNoSeGuardaEnCache() {
        when(credenciales.buscarPorEmail(anyString())).thenThrow(new IllegalStateException("BD caída"));

        assertThat(servicio.vigente("luis@cafe.com", "BARISTA")).isTrue();

        // al volver la BD se comprueba de verdad (no quedó guardado el "true" del fallo)
        org.mockito.Mockito.doReturn(Optional.of(cuenta("INACTIVO", "BARISTA")))
                .when(credenciales).buscarPorEmail(anyString());
        assertThat(servicio.vigente("luis@cafe.com", "BARISTA")).isFalse();
    }
}
