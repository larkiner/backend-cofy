package com.cafeteria.api.auth;

import com.cafeteria.api.auth.dto.CambioPasswordRequest;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Con un token robado se podría adivinar la contraseña actual: tras 5 fallos el cambio
 * de contraseña da 429 (como el login), y un cambio correcto limpia el contador.
 */
class PasswordServiceBloqueoTests {

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final IntentosLoginService intentos = new IntentosLoginService(5, Duration.ofMinutes(15), Clock.systemUTC());
    private final InvalidacionSesiones invalidacion = mock(InvalidacionSesiones.class);
    private final OrigenCuenta origen = mock(OrigenCuenta.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private final PasswordService servicio;

    PasswordServiceBloqueoTests() {
        org.mockito.Mockito.when(origen.identificador()).thenReturn("cliente");
        Credenciales ana = new Credenciales(1L, "ana@ejemplo.com", encoder.encode("Clave-Actual-9"),
                "ACTIVO", "CLIENTE", "cliente");
        org.mockito.Mockito.when(origen.buscarPorEmail("ana@ejemplo.com")).thenReturn(Optional.of(ana));
        servicio = new PasswordService(new CredencialService(List.of(origen), encoder),
                invalidacion, encoder, intentos);
    }

    private static CambioPasswordRequest cambio(String actual) {
        return new CambioPasswordRequest(actual, "Clave-Nueva-77");
    }

    private static void esperarEstado(Runnable accion, int estado) {
        assertThatThrownBy(accion::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(estado));
    }

    @Test
    void tras5FallosDeLaContrasenaActualElCambioDa429AunqueLaSextaSeaCorrecta() {
        for (int i = 0; i < 5; i++) {
            esperarEstado(() -> servicio.cambiarPassword("ana@ejemplo.com", cambio("incorrecta")), 401);
        }

        esperarEstado(() -> servicio.cambiarPassword("ana@ejemplo.com", cambio("Clave-Actual-9")), 429);
        verify(origen, never()).actualizarPasswordHash(any(), any());
        verify(invalidacion, never()).invalidarSesionesDe(any());
    }

    @Test
    void unCambioCorrectoLimpiaLosFallosPrevios() {
        for (int i = 0; i < 4; i++) {
            esperarEstado(() -> servicio.cambiarPassword("ana@ejemplo.com", cambio("incorrecta")), 401);
        }
        servicio.cambiarPassword("ana@ejemplo.com", cambio("Clave-Actual-9"));
        verify(invalidacion).invalidarSesionesDe("ana@ejemplo.com");

        // el contador volvió a cero: otros 4 fallos siguen siendo 401, no 429
        for (int i = 0; i < 4; i++) {
            esperarEstado(() -> servicio.cambiarPassword("ana@ejemplo.com", cambio("incorrecta")), 401);
        }
    }

    @Test
    void losFallosDelCambioNoBloqueanElLoginDeLaCuenta() {
        for (int i = 0; i < 5; i++) {
            esperarEstado(() -> servicio.cambiarPassword("ana@ejemplo.com", cambio("incorrecta")), 401);
        }

        assertThat(intentos.bloqueado("ana@ejemplo.com")).isFalse();
    }
}
