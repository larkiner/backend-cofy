package com.cafeteria.api.pedido;

import org.springframework.data.jpa.repository.JpaRepository;

import org.springframework.data.domain.Pageable;

import java.util.List;

public interface PedidoClienteVistaRepository extends JpaRepository<PedidoClienteVista, Long> {

    List<PedidoClienteVista> findByClienteIdOrderByFechaPedidoDesc(Long clienteId, Pageable limite);

    /** Cuántos pedidos del cliente están en ese estado (tope de pendientes de pago). */
    long countByClienteIdAndEstado(Long clienteId, String estado);

    /**
     * Historial de compras: solo los pedidos que el cliente llegó a pagar
     * (se excluye el estado indicado, típicamente PENDIENTE_PAGO), del más
     * reciente al más antiguo.
     */
    List<PedidoClienteVista> findByClienteIdAndEstadoNotOrderByFechaPedidoDesc(
            Long clienteId, String estado, Pageable limite);
}
