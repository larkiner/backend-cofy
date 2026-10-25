package com.cafeteria.api.auth;

import com.cafeteria.api.cliente.ClienteAuth;
import com.cafeteria.api.cliente.ClienteAuthRepository;
import com.cafeteria.api.interno.trabajador.TrabajadorAuthRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

/**
 * Punto único de lectura y verificación de credenciales, sin importar si
 * la cuenta es de un cliente o de un trabajador. Centralizar aquí la
 * distinción entre ambos orígenes evita repetir el mismo {@code if} en
 * cada servicio de auth: para soportar un tercer tipo de cuenta bastaría
 * con tocar esta clase (Principio Abierto/Cerrado).
 */
@Service
@RequiredArgsConstructor
public class CredencialService {

    public static final String ROL_CLIENTE = "CLIENTE";
    private static final String ESTADO_ACTIVO = "ACTIVO";

    /** Vista uniforme de una cuenta autenticable (cliente o personal). */
    public record Credenciales(Long id, String email, String passwordHash, String estado, String rol) {
    }

    private final ClienteAuthRepository clienteAuthRepository;
    private final TrabajadorAuthRepository trabajadorAuthRepository;
    private final PasswordEncoder passwordEncoder;

    /** Ver {@link #credencialesInvalidasSinCuenta}. */
    private String hashFicticio;

    /** ¿Ya existe una cuenta (cliente o trabajador) con ese email? */
    public boolean emailRegistrado(String email) {
        return clienteAuthRepository.existsByEmailIgnoreCase(email)
                || trabajadorAuthRepository.existsByEmailIgnoreCase(email);
    }

    /** Busca la cuenta por email; primero entre clientes, luego entre personal. */
    public Optional<Credenciales> buscarPorEmail(String email) {
        Optional<ClienteAuth> cliente = clienteAuthRepository.findByEmailIgnoreCase(email);
        if (cliente.isPresent()) {
            ClienteAuth c = cliente.get();
            return Optional.of(new Credenciales(
                    c.getId(), c.getEmail(), c.getPasswordHash(), c.getEstado(), ROL_CLIENTE));
        }
        return trabajadorAuthRepository.findByEmailIgnoreCase(email)
                .map(t -> new Credenciales(
                        t.getId(), t.getEmail(), t.getPasswordHash(), t.getEstado(), t.getRol()));
    }

    /** Login: la contraseña debe coincidir y la cuenta estar activa. */
    public void verificarLogin(String passwordPlano, Credenciales creds) {
        verificarPassword(passwordPlano, creds);
        if (!ESTADO_ACTIVO.equals(creds.estado())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "La cuenta está inactiva");
        }
    }

    /** Solo comprueba que la contraseña coincida (p. ej. al cambiarla). */
    public void verificarPassword(String passwordPlano, Credenciales creds) {
        // bcrypt lanza IllegalArgumentException con más de 72 BYTES: ninguna
        // contraseña guardada puede serlo (PoliticaPassword las rechaza), así que
        // es un intento inválido y se responde sin llamar a bcrypt (sin 500).
        if (!PoliticaPassword.cabeEnBcrypt(passwordPlano)
                || !passwordEncoder.matches(passwordPlano, creds.passwordHash())) {
            throw credencialesInvalidas();
        }
    }

    /**
     * Credenciales inválidas para un email que NO existe. Antes de responder se
     * verifica la contraseña contra un hash ficticio, para que el tiempo de
     * respuesta sea parecido al de un email que sí existe (bcrypt tarda ~100 ms)
     * y no sirva para averiguar qué cuentas existen.
     */
    public ResponseStatusException credencialesInvalidasSinCuenta(String passwordPlano) {
        if (PoliticaPassword.cabeEnBcrypt(passwordPlano)) {
            passwordEncoder.matches(passwordPlano, hashFicticio);
        }
        return credencialesInvalidas();
    }

    /** Hash bcrypt de una clave aleatoria: se calcula una vez, con el mismo coste que el real. */
    @PostConstruct
    void prepararHashFicticio() {
        hashFicticio = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /** Mensaje genérico: no revelar si el email existe o no. */
    public static ResponseStatusException credencialesInvalidas() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Email o contraseña incorrectos");
    }
}
