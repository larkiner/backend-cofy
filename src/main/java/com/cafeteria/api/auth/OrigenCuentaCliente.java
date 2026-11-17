package com.cafeteria.api.auth;

import com.cafeteria.api.cliente.ClienteAuth;
import com.cafeteria.api.cliente.ClienteAuthRepository;
import com.cafeteria.api.cliente.ClienteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Cuentas de clientes (datasource cliente). Se busca primero aquí.
 *
 * El UPDATE de contraseña va por una query dedicada: ROL_CLIENTE solo tiene
 * UPDATE sobre password_hash, sin SELECT a la tabla base.
 */
@Component
@Order(1)
@RequiredArgsConstructor
public class OrigenCuentaCliente implements OrigenCuenta {

    public static final String IDENTIFICADOR = "cliente";

    private final ClienteAuthRepository clienteAuthRepository;
    private final ClienteRepository clienteRepository;

    @Override
    public String identificador() {
        return IDENTIFICADOR;
    }

    @Override
    public boolean existePorEmail(String email) {
        return clienteAuthRepository.existsByEmailIgnoreCase(email);
    }

    @Override
    public boolean existeConEtiqueta(String parteLocal, String dominioConArroba) {
        return clienteAuthRepository.existsByEmailStartingWithIgnoreCaseAndEmailEndingWithIgnoreCase(
                parteLocal + "+", dominioConArroba);
    }

    @Override
    public Optional<Credenciales> buscarPorEmail(String email) {
        return clienteAuthRepository.findByEmailIgnoreCase(email).map(this::aCredenciales);
    }

    @Override
    public void actualizarPasswordHash(Credenciales credenciales, String nuevoHash) {
        clienteRepository.actualizarPasswordHash(credenciales.id(), nuevoHash);
    }

    private Credenciales aCredenciales(ClienteAuth c) {
        return new Credenciales(
                c.getId(), c.getEmail(), c.getPasswordHash(), c.getEstado(),
                CredencialService.ROL_CLIENTE, IDENTIFICADOR);
    }
}
