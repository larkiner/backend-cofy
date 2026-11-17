package com.cafeteria.api.interno.pedido;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/** Todas las consultas llevan {@link Pageable}: el tablero nunca devuelve la tabla entera. */
public interface PedidoEmpleadoVistaRepository extends JpaRepository<PedidoEmpleadoVista, Long> {

    List<PedidoEmpleadoVista> findAllByOrderByFechaPedidoDesc(Pageable limite);

    List<PedidoEmpleadoVista> findByEstadoOrderByFechaPedidoAsc(String estado, Pageable limite);

    List<PedidoEmpleadoVista> findBySucursalIdOrderByFechaPedidoDesc(Long sucursalId, Pageable limite);

    List<PedidoEmpleadoVista> findBySucursalIdAndEstadoOrderByFechaPedidoAsc(
            Long sucursalId, String estado, Pageable limite);
}
