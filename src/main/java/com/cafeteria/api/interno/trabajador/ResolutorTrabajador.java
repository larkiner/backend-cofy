package com.cafeteria.api.interno.trabajador;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resuelve al trabajador autenticado a partir del email del JWT. Único lugar
 * con esta búsqueda (antes copiada en varios servicios internos).
 */
@Component
@RequiredArgsConstructor
public class ResolutorTrabajador {

    private final TrabajadorAuthRepository trabajadorAuthRepository;
    private final TrabajadorRepository trabajadorRepository;

    /** Id del trabajador (401 si ya no existe). */
    public Long idDe(String email) {
        return trabajadorAuthRepository.findByEmailIgnoreCase(email)
                .orElseThrow(ResolutorTrabajador::noEncontrado)
                .getId();
    }

    /** Sucursal en la que trabaja (401 si el trabajador ya no existe). */
    public Long sucursalIdDe(String email) {
        return trabajadorRepository.findById(idDe(email))
                .orElseThrow(ResolutorTrabajador::noEncontrado)
                .getSucursalId();
    }

    private static ResponseStatusException noEncontrado() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Trabajador no encontrado");
    }
}
