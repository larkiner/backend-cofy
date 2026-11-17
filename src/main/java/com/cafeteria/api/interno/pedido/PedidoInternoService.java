package com.cafeteria.api.interno.pedido;

import com.cafeteria.api.interno.trabajador.ResolutorTrabajador;
import com.cafeteria.api.pedido.EstadoPedido;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Tablero de pedidos del personal. Las reglas de paso entre estados (qué
 * transición permite el tablero y cuándo se puede entregar) viven en
 * {@link EstadoPedido}; aquí solo se aplican con el pedido bloqueado.
 */
@Service
@RequiredArgsConstructor
public class PedidoInternoService {

    private final PedidoInternoRepository pedidoInternoRepository;
    private final PedidoEmpleadoVistaRepository pedidoEmpleadoVistaRepository;
    private final ResolutorTrabajador resolutorTrabajador;

    /** Tope de filas del tablero: la tabla de pedidos crece sin límite y no se devuelve entera. */
    static final int MAX_FILAS_TABLERO = 500;

    @Transactional(value = "empleadoTransactionManager", readOnly = true)
    public List<PedidoEmpleadoVista> tablero(String estado, Long sucursalId) {
        Pageable limite = PageRequest.of(0, MAX_FILAS_TABLERO);
        if (sucursalId != null && estado != null) {
            return pedidoEmpleadoVistaRepository
                    .findBySucursalIdAndEstadoOrderByFechaPedidoAsc(sucursalId, estado, limite);
        }
        if (estado != null) {
            return pedidoEmpleadoVistaRepository.findByEstadoOrderByFechaPedidoAsc(estado, limite);
        }
        if (sucursalId != null) {
            return pedidoEmpleadoVistaRepository.findBySucursalIdOrderByFechaPedidoDesc(sucursalId, limite);
        }
        return pedidoEmpleadoVistaRepository.findAllByOrderByFechaPedidoDesc(limite);
    }

    public PedidoInterno cambiarEstado(Long pedidoId, String nuevoEstado) {
        return cambiarEstado(pedidoId, nuevoEstado, null);
    }

    /**
     * @param sucursalPermitida si no es null, el pedido debe ser de esa sucursal (si no, 404:
     *        no se revela que existe en otra)
     */
    @Transactional("empleadoTransactionManager")
    public PedidoInterno cambiarEstado(Long pedidoId, String nuevoEstado, Long sucursalPermitida) {
        PedidoInterno pedido = pedidoInternoRepository.findByIdForUpdate(pedidoId)
                .filter(p -> sucursalPermitida == null || sucursalPermitida.equals(p.getSucursalId()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Pedido no encontrado"));

        boolean permitido = EstadoPedido.de(pedido.getEstado())
                .flatMap(EstadoPedido::siguienteEnTablero)
                .filter(siguiente -> siguiente.es(nuevoEstado))
                .isPresent();
        if (!permitido) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Transición no permitida: " + pedido.getEstado() + " -> " + nuevoEstado);
        }

        pedido.setEstado(nuevoEstado);
        return pedidoInternoRepository.save(pedido);
    }

    /** El cliente presenta su código en la sucursal y se le entrega el pedido. */
    public PedidoInterno entregar(String codigoRetiro, String emailEmpleado) {
        return entregar(codigoRetiro, emailEmpleado, null);
    }

    /** Ver {@link #cambiarEstado(Long, String, Long)} para {@code sucursalPermitida}. */
    @Transactional("empleadoTransactionManager")
    public PedidoInterno entregar(String codigoRetiro, String emailEmpleado, Long sucursalPermitida) {
        PedidoInterno pedido = pedidoInternoRepository
                .findByCodigoRetiroForUpdate(codigoRetiro.trim().toUpperCase(java.util.Locale.ROOT))
                .filter(p -> sucursalPermitida == null || sucursalPermitida.equals(p.getSucursalId()))
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Código de retiro no válido"));

        boolean entregable = EstadoPedido.de(pedido.getEstado())
                .map(EstadoPedido::sePuedeEntregar)
                .orElse(false);
        if (!entregable) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El pedido no se puede entregar (estado: " + pedido.getEstado() + ")");
        }

        Long trabajadorId = resolutorTrabajador.idDe(emailEmpleado);

        pedido.setEstado(EstadoPedido.ENTREGADO.name());
        pedido.setTrabajadorId(trabajadorId);
        pedido.setFechaEntrega(LocalDateTime.now());
        return pedidoInternoRepository.save(pedido);
    }
}
