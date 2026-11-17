package com.cafeteria.api.auth;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bloqueo por cuenta ante contraseñas incorrectas: tras {@code max-intentos}
 * fallos para un mismo email dentro de la ventana, el login responde 429 hasta
 * que la ventana (contada desde el primer fallo) termina. Es el "límite por
 * usuario" de quien aún no tiene token, y frena la fuerza bruta contra UNA
 * cuenta aunque el atacante rote de IP (el límite por IP no lo cubre).
 *
 * Cuenta los fallos tanto si el email existe como si no, para no revelar qué
 * cuentas existen. Un login correcto limpia el contador.
 *
 * Ojo: un tercero puede bloquear a propósito la cuenta de otra persona
 * enviando contraseñas erróneas (denegación de servicio dirigida); es el
 * costo habitual de este tipo de bloqueo y la ventana corta lo acota.
 *
 * En memoria a propósito, como {@link TokenBlacklistService}: una sola
 * instancia y sin tabla en el esquema. Con varias instancias hay que mover
 * esto a un almacén compartido.
 */
@Service
public class IntentosLoginService implements ControlIntentosLogin {

    /** Cota de memoria: nº máximo de emails rastreados a la vez. */
    private static final int MAX_CLAVES = 10_000;

    private record Intentos(Instant inicioVentana, int conteo) {
    }

    private final Map<String, Intentos> intentos = new ConcurrentHashMap<>();
    private final int maxIntentos;
    private final Duration ventana;
    private final Clock reloj;

    @Autowired
    public IntentosLoginService(@Value("${app.login.max-intentos:5}") int maxIntentos,
                                @Value("${app.login.bloqueo-minutos:15}") long bloqueoMinutos) {
        this(maxIntentos, Duration.ofMinutes(bloqueoMinutos), Clock.systemUTC());
    }

    /** Para pruebas: permite fijar el reloj. */
    IntentosLoginService(int maxIntentos, Duration ventana, Clock reloj) {
        this.maxIntentos = maxIntentos;
        this.ventana = ventana;
        this.reloj = reloj;
    }

    /** ¿La cuenta está bloqueada ahora mismo? Se consulta ANTES de verificar la contraseña. */
    @Override
    public boolean bloqueado(String email) {
        Intentos actual = intentos.get(normalizar(email));
        return actual != null
                && !expirado(actual, reloj.instant())
                && actual.conteo() >= maxIntentos;
    }

    /** Anota un fallo de contraseña (existiera o no la cuenta). */
    @Override
    public void registrarFallo(String email) {
        Instant ahora = reloj.instant();
        String clave = normalizar(email);
        if (intentos.size() >= MAX_CLAVES) {
            intentos.values().removeIf(i -> expirado(i, ahora));
            if (intentos.size() >= MAX_CLAVES && !intentos.containsKey(clave)) {
                return; // sigue lleno de ventanas vivas: no se rastrean claves nuevas
            }
        }
        intentos.compute(clave, (k, actual) -> {
            if (actual == null || expirado(actual, ahora)) {
                return new Intentos(ahora, 1);
            }
            return new Intentos(actual.inicioVentana(), actual.conteo() + 1);
        });
    }

    /** Login correcto: se olvidan los fallos previos de esa cuenta. */
    @Override
    public void limpiar(String email) {
        intentos.remove(normalizar(email));
    }

    private boolean expirado(Intentos i, Instant ahora) {
        return i.inicioVentana().plus(ventana).isBefore(ahora);
    }

    private static String normalizar(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
