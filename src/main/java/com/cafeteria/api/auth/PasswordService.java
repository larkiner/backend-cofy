package com.cafeteria.api.auth;

import com.cafeteria.api.auth.dto.CambioPasswordRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Cambio de contraseña del usuario autenticado.
 *
 * El destino del UPDATE difiere por permisos de BD (ROL_CLIENTE solo tiene
 * UPDATE sobre password_hash, sin SELECT a la tabla); esa diferencia vive en
 * cada {@link OrigenCuenta}, no aquí.
 */
@Service
@RequiredArgsConstructor
public class PasswordService {

    private final CredencialService credencialService;
    private final InvalidacionSesiones invalidacionSesionService;
    private final PasswordEncoder passwordEncoder;
    private final ControlIntentosLogin intentos;

    /** Prefijo propio: los fallos al cambiar la contraseña no se mezclan con los del login. */
    private static final String PREFIJO_INTENTOS = "cambio-password:";

    public void cambiarPassword(String email, CambioPasswordRequest request) {
        String clave = PREFIJO_INTENTOS + email;
        // Con un token robado se podría adivinar la contraseña actual sin freno por
        // cuenta (el límite por IP se esquiva rotando de IP): mismos topes que el login.
        if (intentos.bloqueado(clave)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Demasiados intentos fallidos. Inténtalo en unos minutos.");
        }
        Credenciales creds = credencialService.buscarPorEmail(email)
                .orElseThrow(CredencialService::credencialesInvalidas);
        try {
            credencialService.verificarPassword(request.passwordActual(), creds);
        } catch (ResponseStatusException e) {
            intentos.registrarFallo(clave);
            throw e;
        }
        intentos.limpiar(clave);

        PoliticaPassword.validar(request.passwordNueva());

        String nuevoHash = passwordEncoder.encode(request.passwordNueva());

        credencialService.actualizarPasswordHash(creds, nuevoHash);

        // Al cambiar la contraseña, cualquier token emitido antes deja de
        // servir: se cierran todas las sesiones activas (incluida la actual).
        invalidacionSesionService.invalidarSesionesDe(creds.email());
    }
}
