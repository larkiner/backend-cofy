package com.cafeteria.api.pedido;

import com.cafeteria.api.menu.MenuItem;
import com.cafeteria.api.menu.MenuRepository;
import com.cafeteria.api.pedido.dto.CrearPedidoRequest;
import com.cafeteria.api.pedido.dto.ItemPedidoRequest;
import com.cafeteria.api.pedido.dto.PedidoCreadoResponse;
import com.cafeteria.api.pedido.dto.PedidoDetalleResponse;
import com.cafeteria.api.sucursal.SucursalActivaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Creación y consulta de los pedidos del cliente. Los pagos viven en
 * {@link PagoPedidoService}.
 */
@Service
@RequiredArgsConstructor
public class PedidoService {

    private final PedidoRepository pedidoRepository;
    private final DetallePedidoRepository detallePedidoRepository;
    private final DetallePedidoVistaRepository detallePedidoVistaRepository;
    private final PedidoClienteVistaRepository pedidoClienteVistaRepository;
    private final MenuRepository menuRepository;
    private final SucursalActivaRepository sucursalActivaRepository;
    private final PedidosDelCliente pedidosDelCliente;

    /** Tope de pedidos en PENDIENTE_PAGO por cliente (0 o menos = sin tope). */
    @Value("${app.pedidos.max-pendientes-por-cliente:0}")
    private int maxPendientesPorCliente;

    /** Tope de filas en el listado y el historial: crecen sin límite con cada compra. */
    static final int MAX_FILAS_LISTADO = 200;

    /**
     * Crea el pedido con su detalle en una sola transacción.
     * El precio SIEMPRE se toma del menú en la BD (nunca del cliente).
     */
    @Transactional("clienteTransactionManager")
    public PedidoCreadoResponse crear(String emailCliente, CrearPedidoRequest request) {
        Long clienteId = pedidosDelCliente.clienteIdDe(emailCliente);

        // Sin tope, un cliente (o un script con su token) llenaría la base de pedidos
        // huérfanos: cada petición crea filas y no hay nada que se las cobre.
        if (maxPendientesPorCliente > 0
                && pedidoClienteVistaRepository.countByClienteIdAndEstado(
                        clienteId, EstadoPedido.PENDIENTE_PAGO.name()) >= maxPendientesPorCliente) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Tienes demasiados pedidos pendientes de pago. Págalos o espera a que se cancelen.");
        }

        sucursalActivaRepository.findById(request.sucursalId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "La sucursal no existe o no está activa"));

        // Una sola consulta para todos los ítems (en vez de una por ítem):
        // el precio se sigue releyendo siempre del menú en la BD, solo que
        // en lote.
        List<Long> productoIds = request.items().stream()
                .map(ItemPedidoRequest::productoId)
                .distinct()
                .toList();
        Map<Long, MenuItem> menuPorProducto = menuRepository.findAllById(productoIds).stream()
                .collect(Collectors.toMap(MenuItem::getProductoId, Function.identity()));

        var calculo = LineasPedido.calcular(request.items(),
                ItemPedidoRequest::productoId, ItemPedidoRequest::cantidad,
                id -> {
                    MenuItem producto = menuPorProducto.get(id);
                    if (producto == null) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "El producto " + id + " no existe o no está disponible");
                    }
                    return producto.getPrecio();
                });

        Pedido pedido = new Pedido();
        pedido.setClienteId(clienteId);
        pedido.setSucursalId(request.sucursalId());
        pedido.setTotal(calculo.total());
        pedidoRepository.save(pedido);

        for (LineasPedido.Linea linea : calculo.lineas()) {
            var detalle = new DetallePedido();
            detalle.setPedidoId(pedido.getId());
            detalle.setProductoId(linea.productoId());
            detalle.setCantidad(linea.cantidad());
            detalle.setPrecioUnitario(linea.precioUnitario());
            detallePedidoRepository.save(detalle);
        }

        return new PedidoCreadoResponse(pedido.getId(), calculo.total(),
                EstadoPedido.PENDIENTE_PAGO.name());
    }

    @Transactional(value = "clienteTransactionManager", readOnly = true)
    public List<PedidoClienteVista> misPedidos(String emailCliente) {
        return pedidoClienteVistaRepository
                .findByClienteIdOrderByFechaPedidoDesc(pedidosDelCliente.clienteIdDe(emailCliente),
                        PageRequest.of(0, MAX_FILAS_LISTADO));
    }

    /**
     * Historial de compras del cliente: solo los pedidos que llegó a pagar
     * (se excluyen los que quedaron en PENDIENTE_PAGO).
     */
    @Transactional(value = "clienteTransactionManager", readOnly = true)
    public List<PedidoClienteVista> historialCompras(String emailCliente) {
        return pedidoClienteVistaRepository
                .findByClienteIdAndEstadoNotOrderByFechaPedidoDesc(
                        pedidosDelCliente.clienteIdDe(emailCliente),
                        EstadoPedido.PENDIENTE_PAGO.name(),
                        PageRequest.of(0, MAX_FILAS_LISTADO));
    }

    @Transactional(value = "clienteTransactionManager", readOnly = true)
    public PedidoDetalleResponse detalle(String emailCliente, Long pedidoId) {
        PedidoClienteVista pedido = pedidosDelCliente.pedidoDelCliente(emailCliente, pedidoId);
        return new PedidoDetalleResponse(pedido,
                detallePedidoVistaRepository.findByPedidoIdOrderById(pedidoId));
    }
}
