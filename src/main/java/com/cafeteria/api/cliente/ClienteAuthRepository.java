package com.cafeteria.api.cliente;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ClienteAuthRepository extends JpaRepository<ClienteAuth, Long> {

    Optional<ClienteAuth> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);

    /**
     * ¿Hay un correo {@code <local>+etiqueta@dominio}? Se usa para rechazar altas
     * con alias {@code +etiqueta} de una cuenta que ya existe. Los comodines de
     * {@code prefijo}/{@code sufijo} los escapa Spring Data; usa el índice
     * {@code UPPER(email)} (rango por el prefijo).
     */
    boolean existsByEmailStartingWithIgnoreCaseAndEmailEndingWithIgnoreCase(String prefijo, String sufijo);
}
