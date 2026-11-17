package com.cafeteria.api.auth;

import com.cafeteria.api.auth.dto.AuthResponse;
import com.cafeteria.api.auth.dto.LoginRequest;
import com.cafeteria.api.cliente.ClienteAuthRepository;
import com.cafeteria.api.cliente.ClienteRepository;
import com.cafeteria.api.interno.trabajador.TrabajadorAuthRepository;
import com.cafeteria.api.interno.trabajador.TrabajadorRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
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
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Contraseñas de más de 72 bytes, política de contraseñas, bloqueo por cuenta y
 * mitigación del oráculo de tiempo en el login. Sin Oracle: repositorios simulados.
 */
class LoginSeguroTests {

    private final PasswordEncoder encoder = spy(new BCryptPasswordEncoder(4));
    private final ClienteAuthRepository clientes = mock(ClienteAuthRepository.class);
    private final TrabajadorAuthRepository trabajadores = mock(TrabajadorAuthRepository.class);
    private final CredencialService credenciales = new CredencialService(
            List.of(new OrigenCuentaCliente(clientes, mock(ClienteRepository.class)),
                    new OrigenCuentaTrabajador(trabajadores, mock(TrabajadorRepository.class))),
            encoder);
    private final JwtService jwt = new JwtService("clave-de-prueba-de-al-menos-32-bytes-ok!", 3_600_000);
    private final IntentosLoginService intentos =
            new IntentosLoginService(5, Duration.ofMinutes(15), Clock.systemUTC());
    private final SesionService sesion =
            new SesionService(credenciales, jwt, new TokenBlacklistService(), intentos);

    /** Más de 72 bytes aunque tenga solo 40 caracteres: 'á' ocupa 2 bytes en UTF-8. */
    private static final String MULTIBYTE_LARGA = "á".repeat(40);

    private Credenciales cuentaDeAna() {
        return new Credenciales(1L, "ana@ejemplo.com", encoder.encode("Clave-Segura-9"), "ACTIVO", "CLIENTE",
                OrigenCuentaCliente.IDENTIFICADOR);
    }

    // ---------------------------- 72 bytes ----------------------------

    @Test
    void passwordDeMasDe72BytesEsCredencialInvalidaSinLlamarABcrypt() {
        assertThat(MULTIBYTE_LARGA.length()).isLessThanOrEqualTo(72);

        assertThatThrownBy(() -> credenciales.verificarPassword(MULTIBYTE_LARGA, cuentaDeAna()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(401));
        verify(encoder, never()).matches(any(), any());
    }

    @Test
    void laPoliticaRechazaMasDe72BytesConUn400EnEspanol() {
        assertThatThrownBy(() -> PoliticaPassword.validar(MULTIBYTE_LARGA))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(400);
                    assertThat(e.getReason()).contains("72 bytes");
                });
    }

    @Test
    void laPoliticaAceptaExactamente72Bytes() {
        PoliticaPassword.validar("aB3$".repeat(18)); // 72 bytes
        assertThatThrownBy(() -> PoliticaPassword.validar("aB3$".repeat(18) + "x"))
                .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void laPoliticaSigueRechazandoLasClavesTriviales() {
        assertThatThrownBy(() -> PoliticaPassword.validar("12345678"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> PoliticaPassword.validar("password"))
                .isInstanceOf(ResponseStatusException.class);
    }

    // ---------------------------- oráculo de tiempo ----------------------------

    @Test
    void emailInexistenteVerificaContraUnHashFicticio() {
        credenciales.prepararHashFicticio();

        ResponseStatusException ex = credenciales.credencialesInvalidasSinCuenta("Clave-Segura-9");

        assertThat(ex.getStatusCode().value()).isEqualTo(401);
        assertThat(ex.getReason()).isEqualTo("Email o contraseña incorrectos");
        verify(encoder).matches(any(), any()); // se gastó el tiempo de un bcrypt
    }

    // ---------------------------- bloqueo por cuenta ----------------------------

    @Test
    void tras5FallosElLoginDa429AntesDeVerificarLaContrasena() {
        credenciales.prepararHashFicticio();
        when(clientes.findByEmailIgnoreCase("ana@ejemplo.com")).thenReturn(Optional.empty());
        when(trabajadores.findByEmailIgnoreCase("ana@ejemplo.com")).thenReturn(Optional.empty());
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> sesion.login(new LoginRequest("ana@ejemplo.com", "mala")))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode().value()).isEqualTo(401));
        }

        assertThatThrownBy(() -> sesion.login(new LoginRequest("ANA@ejemplo.com", "Clave-Segura-9")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
                    assertThat(e.getReason()).isEqualTo(
                            "Demasiados intentos fallidos para esta cuenta. Inténtalo en unos minutos.");
                });
    }

    @Test
    void unLoginCorrectoLimpiaElContadorDeFallos() {
        var cliente = mock(com.cafeteria.api.cliente.ClienteAuth.class);
        when(cliente.getId()).thenReturn(1L);
        when(cliente.getEmail()).thenReturn("ana@ejemplo.com");
        String hash = encoder.encode("Clave-Segura-9");
        when(cliente.getPasswordHash()).thenReturn(hash);
        when(cliente.getEstado()).thenReturn("ACTIVO");
        when(clientes.findByEmailIgnoreCase("ana@ejemplo.com")).thenReturn(Optional.of(cliente));

        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> sesion.login(new LoginRequest("ana@ejemplo.com", "mala")))
                    .isInstanceOf(ResponseStatusException.class);
        }
        AuthResponse ok = sesion.login(new LoginRequest("ana@ejemplo.com", "Clave-Segura-9"));
        assertThat(ok.email()).isEqualTo("ana@ejemplo.com");

        // tras el éxito el contador volvió a cero: 4 fallos más no bloquean
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> sesion.login(new LoginRequest("ana@ejemplo.com", "mala")))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode().value()).isEqualTo(401));
        }
        assertThat(intentos.bloqueado("ana@ejemplo.com")).isFalse();
    }
}
