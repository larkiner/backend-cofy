package com.cafeteria.api.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Comprueba contra la BD que la cuenta de un token siga activa y con el mismo rol,
 * guardando el resultado unos segundos ({@code app.jwt.revalidacion-segundos}, 60 por
 * defecto) para no consultar la BD en cada petición: una desactivación o un cambio de
 * rol surte efecto en como máximo ese tiempo, no en 24 h.
 *
 * Si la BD falla al comprobar, NO se rechaza el token (la firma ya es válida y con la
 * BD caída casi ningún endpoint funciona; rechazar haría que el frontend cierre la
 * sesión de todos por un fallo pasajero): se anota en el log y no se guarda en caché.
 * En memoria, como el resto del estado de sesión (una sola instancia).
 */
@Service
public class VigenciaCuentaService implements VigenciaCuenta {

    private static final Logger log = LoggerFactory.getLogger(VigenciaCuentaService.class);

    /** Cota de memoria: nº máximo de cuentas en caché a la vez. */
    private static final int MAX_CLAVES = 10_000;

    private record Resultado(boolean vigente, String rol, Instant caduca) {
    }

    private final Map<String, Resultado> cache = new ConcurrentHashMap<>();
    private final CredencialService credenciales;
    private final Duration vida;
    private final Clock reloj;

    @Autowired
    public VigenciaCuentaService(CredencialService credenciales,
                                 @Value("${app.jwt.revalidacion-segundos:60}") long segundos) {
        this(credenciales, Duration.ofSeconds(segundos), Clock.systemUTC());
    }

    /** Para pruebas: permite fijar el reloj. */
    VigenciaCuentaService(CredencialService credenciales, Duration vida, Clock reloj) {
        this.credenciales = credenciales;
        this.vida = vida;
        this.reloj = reloj;
    }

    @Override
    public boolean vigente(String email, String rol) {
        String clave = CorreoElectronico.normalizar(email);
        Instant ahora = reloj.instant();
        Resultado guardado = cache.get(clave);
        if (guardado != null && guardado.caduca().isAfter(ahora)) {
            return guardado.vigente() && guardado.rol().equals(rol);
        }

        Resultado nuevo;
        try {
            nuevo = credenciales.buscarPorEmail(clave)
                    .map(c -> new Resultado("ACTIVO".equals(c.estado()), c.rol(), ahora.plus(vida)))
                    .orElseGet(() -> new Resultado(false, "", ahora.plus(vida)));
        } catch (RuntimeException e) {
            log.warn("No se pudo comprobar la vigencia de una cuenta (se deja pasar el token): {}",
                    e.getClass().getSimpleName());
            return true;
        }

        if (cache.size() >= MAX_CLAVES) {
            cache.values().removeIf(r -> !r.caduca().isAfter(ahora));
        }
        if (cache.size() < MAX_CLAVES) {
            cache.put(clave, nuevo);
        }
        return nuevo.vigente() && nuevo.rol().equals(rol);
    }
}
