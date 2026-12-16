package com.cafeteria.api.pedido;

import com.cafeteria.api.menu.MenuItem;
import com.cafeteria.api.menu.MenuRepository;
import com.cafeteria.api.pedido.dto.CrearPedidoRequest;
import com.cafeteria.api.pedido.dto.ContactoInvitadoRequest;
import com.cafeteria.api.pedido.dto.CrearPedidoInvitadoRequest;
import com.cafeteria.api.pedido.dto.ItemPedidoRequest;
import com.cafeteria.api.pedido.dto.PedidoCreadoResponse;
import com.cafeteria.api.pedido.dto.PedidoDetalleResponse;
import com.cafeteria.api.pedido.dto.PedidoInvitadoCreadoResponse;
import com.cafeteria.api.sucursal.SucursalActivaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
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
    private final PedidosDelInvitado pedidosDelInvitado;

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

        Pedido pedido = new Pedido();
        pedido.setClienteId(clienteId);
        BigDecimal total = guardarConDetalle(pedido, request.sucursalId(), request.items());

        return new PedidoCreadoResponse(pedido.getId(), total, EstadoPedido.PENDIENTE_PAGO.name());
    }

    /**
     * Crea un pedido de invitado (compra sin registro). Queda sin CLIENTE_ID,
     * así que no suma puntos. Devuelve una sola vez el token de acceso; en la
     * BD solo queda su hash.
     */
    @Transactional("clienteTransactionManager")
    public PedidoInvitadoCreadoResponse crearInvitado(CrearPedidoInvitadoRequest request) {
        ContactoInvitadoRequest contacto = request.contacto();
        String token = TokenInvitado.generar();

        Pedido pedido = new Pedido();
        pedido.setInvitadoNombre(contacto.nombre().trim());
        pedido.setInvitadoEmail(contacto.email().trim());
        pedido.setInvitadoTelefono(contacto.telefono());
        pedido.setTokenInvitadoHash(TokenInvitado.hash(token));
        BigDecimal total = guardarConDetalle(pedido, request.sucursalId(), request.items());

        return new PedidoInvitadoCreadoResponse(
                pedido.getId(), total, EstadoPedido.PENDIENTE_PAGO.name(), token);
    }

    /** Estado del pedido de invitado (para mostrar el código tras pagar). */
    @Transactional(value = "clienteTransactionManager", readOnly = true)
    public PedidoClienteVista pedidoInvitado(Long pedidoId, String token) {
        return pedidosDelInvitado.pedidoDelInvitado(pedidoId, token).pedido();
    }

    /**
     * Valida la sucursal, relee en lote los precios del menú, y guarda el
     * pedido con su detalle. Devuelve el total calculado.
     */
    private BigDecimal guardarConDetalle(Pedido pedido, Long sucursalId, List<ItemPedidoRequest> items) {
        sucursalActivaRepository.findById(sucursalId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "La sucursal no existe o no está activa"));

        // Una sola consulta para todos los ítems (en vez de una por ítem):
        // el precio se sigue releyendo siempre del menú en la BD, solo que
        // en lote.
        List<Long> productoIds = items.stream()
                .map(ItemPedidoRequest::productoId)
                .distinct()
                .toList();
        Map<Long, MenuItem> menuPorProducto = menuRepository.findAllById(productoIds).stream()
                .collect(Collectors.toMap(MenuItem::getProductoId, Function.identity()));

        var calculo = LineasPedido.calcular(items,
                ItemPedidoRequest::productoId, ItemPedidoRequest::cantidad,
                id -> {
                    MenuItem producto = menuPorProducto.get(id);
                    if (producto == null) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "El producto " + id + " no existe o no está disponible");
                    }
                    return producto.getPrecio();
                });

        pedido.setSucursalId(sucursalId);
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

        return calculo.total();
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
