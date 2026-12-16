package com.cafeteria.api.cliente;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ClientePuntosRepository extends JpaRepository<ClientePuntos, Long> {

    Optional<ClientePuntos> findByEmailIgnoreCase(String email);
}
