package com.cafeteria.api.interno.pedido.dto;

import com.cafeteria.api.interno.pedido.PedidoEmpleadoVista;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Fila del tablero del personal: los mismos campos de {@code VW_PEDIDOS_EMPLEADO}
 * más los ítems del pedido (solo en los estados activos; en el resto, lista vacía).
 */
public record PedidoTableroResponse(
        Long pedidoId,
        String codigoRetiro,
        LocalDateTime fechaPedido,
        LocalDateTime fechaEntrega,
        String estado,
        BigDecimal total,
        Long sucursalId,
        Long trabajadorId,
        Long clienteId,
        String clienteNombre,
        String clienteTelefono,
        List<ItemTablero> items) {

    public static PedidoTableroResponse de(PedidoEmpleadoVista vista, List<ItemTablero> items) {
        return new PedidoTableroResponse(
                vista.getPedidoId(),
                vista.getCodigoRetiro(),
                vista.getFechaPedido(),
                vista.getFechaEntrega(),
                vista.getEstado(),
                vista.getTotal(),
                vista.getSucursalId(),
                vista.getTrabajadorId(),
                vista.getClienteId(),
                vista.getClienteNombre(),
                vista.getClienteTelefono(),
                items);
    }
}
