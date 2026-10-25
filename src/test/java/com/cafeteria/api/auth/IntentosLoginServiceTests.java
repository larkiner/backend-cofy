package com.cafeteria.api.auth;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** Bloqueo por cuenta del login: sin Oracle ni contexto de Spring. */
class IntentosLoginServiceTests {

    private static final class RelojManual extends Clock {
        private Instant ahora = Instant.parse("2026-10-25T12:00:00Z");

        void avanzar(Duration d) {
            ahora = ahora.plus(d);
        }

        @Override
        public ZoneId getZone() {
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

    private final RelojManual reloj = new RelojManual();
    private final IntentosLoginService servicio =
            new IntentosLoginService(5, Duration.ofMinutes(15), reloj);

    @Test
    void bloqueaTrasLosFallosConfigurados() {
        for (int i = 0; i < 4; i++) {
            servicio.registrarFallo("ana@ejemplo.com");
        }
        assertThat(servicio.bloqueado("ana@ejemplo.com")).isFalse();

        servicio.registrarFallo("ana@ejemplo.com");

        assertThat(servicio.bloqueado("ana@ejemplo.com")).isTrue();
    }

    @Test
    void normalizaElEmailConTrimYMinusculas() {
        for (int i = 0; i < 5; i++) {
            servicio.registrarFallo("  ANA@Ejemplo.COM ");
        }

        assertThat(servicio.bloqueado("ana@ejemplo.com")).isTrue();
    }

    @Test
    void cuentaFallosDeEmailsQueNoExistenIgualQueLosDemas() {
        // El servicio no sabe si la cuenta existe: el mismo contador para todos.
        for (int i = 0; i < 5; i++) {
            servicio.registrarFallo("fantasma@ejemplo.com");
        }
        assertThat(servicio.bloqueado("fantasma@ejemplo.com")).isTrue();
    }

    @Test
    void cadaCuentaTieneSuPropioContador() {
        for (int i = 0; i < 5; i++) {
            servicio.registrarFallo("ana@ejemplo.com");
        }
        assertThat(servicio.bloqueado("luis@ejemplo.com")).isFalse();
    }

    @Test
    void unLoginCorrectoLimpiaElContador() {
        for (int i = 0; i < 4; i++) {
            servicio.registrarFallo("ana@ejemplo.com");
        }
        servicio.limpiar("ana@ejemplo.com");
        servicio.registrarFallo("ana@ejemplo.com");

        assertThat(servicio.bloqueado("ana@ejemplo.com")).isFalse();
    }

    @Test
    void elBloqueoTerminaCuandoVenceLaVentana() {
        for (int i = 0; i < 5; i++) {
            servicio.registrarFallo("ana@ejemplo.com");
        }
        reloj.avanzar(Duration.ofMinutes(14));
        assertThat(servicio.bloqueado("ana@ejemplo.com")).isTrue();

        reloj.avanzar(Duration.ofMinutes(2));

        assertThat(servicio.bloqueado("ana@ejemplo.com")).isFalse();
        // y los fallos viejos no se arrastran a la ventana nueva
        servicio.registrarFallo("ana@ejemplo.com");
        assertThat(servicio.bloqueado("ana@ejemplo.com")).isFalse();
    }

    @Test
    void losFallosFueraDeLaVentanaNoSeSuman() {
        for (int i = 0; i < 4; i++) {
            servicio.registrarFallo("ana@ejemplo.com");
        }
        reloj.avanzar(Duration.ofMinutes(16));

        servicio.registrarFallo("ana@ejemplo.com");

        assertThat(servicio.bloqueado("ana@ejemplo.com")).isFalse();
    }
}
