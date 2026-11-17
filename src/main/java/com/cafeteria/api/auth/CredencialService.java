package com.cafeteria.api.auth;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Punto único de lectura y verificación de credenciales, sin importar si
 * la cuenta es de un cliente o de un trabajador. Centralizar aquí la
 * distinción entre ambos orígenes evita repetir el mismo {@code if} en
 * cada servicio de auth. Para soportar un tercer tipo de cuenta basta con
 * añadir una implementación de {@link OrigenCuenta}; esta clase no cambia
 * (Principio Abierto/Cerrado).
 */
@Service
@RequiredArgsConstructor
public class CredencialService {

    public static final String ROL_CLIENTE = "CLIENTE";
    private static final String ESTADO_ACTIVO = "ACTIVO";

    /** Orígenes de cuentas, en orden de búsqueda (clientes primero, luego personal). */
    private final List<OrigenCuenta> origenes;
    private final PasswordEncoder passwordEncoder;

    /** Ver {@link #credencialesInvalidasSinCuenta}. */
    private String hashFicticio;

    /**
     * ¿Ya existe una cuenta (de cualquier origen) con ese email o con un alias
     * equivalente ({@code ana+tienda@x.com} ≡ {@code ana@x.com})? Mayúsculas y espacios
     * no cuentan. La BD lo garantiza además con los índices únicos {@code UPPER(email)}
     * (ante dos altas simultáneas gana una y la otra recibe 409).
     */
    public boolean emailRegistrado(String email) {
        String normalizado = CorreoElectronico.normalizar(email);
        String canonico = CorreoElectronico.canonico(normalizado);
        String local = CorreoElectronico.parteLocalCanonica(normalizado);
        String dominio = CorreoElectronico.dominioConArroba(normalizado);
        return origenes.stream().anyMatch(o ->
                o.existePorEmail(normalizado)
                        || (!canonico.equals(normalizado) && o.existePorEmail(canonico))
                        || (!local.isEmpty() && !dominio.isEmpty() && o.existeConEtiqueta(local, dominio)));
    }

    /** Busca la cuenta por email en cada origen, respetando su orden. */
    public Optional<Credenciales> buscarPorEmail(String email) {
        for (OrigenCuenta origen : origenes) {
            Optional<Credenciales> encontrada = origen.buscarPorEmail(email);
            if (encontrada.isPresent()) {
                return encontrada;
            }
        }
        return Optional.empty();
    }

    /**
     * Guarda el nuevo hash en el origen del que salió la cuenta (el que
     * marcó las {@link Credenciales}), no en el primero que "parezca" servir.
     */
    public void actualizarPasswordHash(Credenciales creds, String nuevoHash) {
        origenes.stream()
                .filter(o -> o.atiende(creds))
                .findFirst()
                .orElseThrow(CredencialService::credencialesInvalidas)
                .actualizarPasswordHash(creds, nuevoHash);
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

    /**
     * Dos orígenes con el mismo identificador harían que una cuenta se guardara
     * en el origen equivocado: se detecta al arrancar, no al cambiar una contraseña.
     */
    @PostConstruct
    void validarOrigenesUnicos() {
        Set<String> vistos = new HashSet<>();
        for (OrigenCuenta origen : origenes) {
            if (!vistos.add(origen.identificador())) {
                throw new IllegalStateException(
                        "Dos orígenes de cuenta comparten el identificador '" + origen.identificador() + "'");
            }
        }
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
