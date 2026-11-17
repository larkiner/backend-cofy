package com.cafeteria.api.auth;

import com.cafeteria.api.interno.trabajador.Trabajador;
import com.cafeteria.api.interno.trabajador.TrabajadorAuthRepository;
import com.cafeteria.api.interno.trabajador.TrabajadorRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Cuentas del personal (datasource empleado). Se busca después de los
 * clientes. El personal sí puede cargar y guardar su entidad completa.
 */
@Component
@Order(2)
@RequiredArgsConstructor
public class OrigenCuentaTrabajador implements OrigenCuenta {

    public static final String IDENTIFICADOR = "trabajador";

    private final TrabajadorAuthRepository trabajadorAuthRepository;
    private final TrabajadorRepository trabajadorRepository;

    @Override
    public String identificador() {
        return IDENTIFICADOR;
    }

    @Override
    public boolean existePorEmail(String email) {
        return trabajadorAuthRepository.existsByEmailIgnoreCase(email);
    }

    @Override
    public boolean existeConEtiqueta(String parteLocal, String dominioConArroba) {
        return trabajadorAuthRepository.existsByEmailStartingWithIgnoreCaseAndEmailEndingWithIgnoreCase(
                parteLocal + "+", dominioConArroba);
    }

    @Override
    public Optional<Credenciales> buscarPorEmail(String email) {
        return trabajadorAuthRepository.findByEmailIgnoreCase(email)
                .map(t -> new Credenciales(
                        t.getId(), t.getEmail(), t.getPasswordHash(), t.getEstado(), t.getRol(),
                        IDENTIFICADOR));
    }

    @Override
    public void actualizarPasswordHash(Credenciales credenciales, String nuevoHash) {
        Trabajador trabajador = trabajadorRepository.findById(credenciales.id())
                .orElseThrow(CredencialService::credencialesInvalidas);
        trabajador.setPasswordHash(nuevoHash);
        trabajadorRepository.save(trabajador);
    }
}
