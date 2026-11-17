package com.cafeteria.api.interno.trabajador;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Consultas de perfil y directorio de personal (el alta vive en {@link TrabajadorAdminService}). */
@Service
@RequiredArgsConstructor
public class TrabajadorConsultaService {

    private final TrabajadorPerfilRepository trabajadorPerfilRepository;

    @Transactional(value = "empleadoTransactionManager", readOnly = true)
    public TrabajadorPerfil miPerfil(String email) {
        return trabajadorPerfilRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Perfil no encontrado"));
    }

    @Transactional(value = "empleadoTransactionManager", readOnly = true)
    public List<TrabajadorPerfil> listar() {
        return trabajadorPerfilRepository.findAllByOrderByNombreAsc();
    }
}
