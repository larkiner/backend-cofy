package com.cafeteria.api.pedido;

import com.cafeteria.api.cliente.ClienteAuthRepository;
import com.cafeteria.api.menu.MenuItem;
import com.cafeteria.api.menu.MenuRepository;
import com.cafeteria.api.pedido.dto.ContactoInvitadoRequest;
import com.cafeteria.api.pedido.dto.CrearPedidoInvitadoRequest;
import com.cafeteria.api.pedido.dto.CrearPedidoRequest;
import com.cafeteria.api.pedido.dto.ItemPedidoRequest;
import com.cafeteria.api.pedido.dto.PedidoCreadoResponse;
import com.cafeteria.api.pedido.dto.PedidoDetalleResponse;
import com.cafeteria.api.pedido.dto.PedidoInvitadoCreadoResponse;
import com.cafeteria.api.pedido.dto.StripePaymentIntentResponse;
import com.cafeteria.api.sucursal.SucursalActivaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PedidoService {

    private final PedidoRepository pedidoRepository;
    private final DetallePedidoRepository detallePedidoRepository;
    private final DetallePedidoVistaRepository detallePedidoVistaRepository;
    private final PagoRepository pagoRepository;
    private final PedidoClienteVistaRepository pedidoClienteVistaRepository;
    private final MenuRepository menuRepository;
    private final SucursalActivaRepository sucursalActivaRepository;
    private final ClienteAuthRepository clienteAuthRepository;
    private final PedidoInvitadoAccesoRepository pedidoInvitadoAccesoRepository;
    // Abstracción de la pasarela de pagos (DIP): PedidoService no sabe
    // si detrás hay una simulación o una pasarela real.
    private final PasarelaPago pasarelaPago;
    private final StripePaymentService stripePaymentService;

    /**
     * Si false, el cliente NO puede autoconfirmar su pago (endpoint solo
     * de desarrollo). En producción debe ir en false: la aprobación real
     * llega por webhook de la pasarela, no desde el cliente.
     */
    @Value("${app.pagos.simulacion-habilitada:false}")
    private boolean simulacionHabilitada;

    /**
     * Crea el pedido del cliente autenticado con su detalle en una sola
     * transacción. El precio SIEMPRE se toma del menú en la BD (nunca del
     * cliente). Al pagarse, el trigger TRG_PEDIDOS_PUNTOS le suma puntos.
     */
    @Transactional("clienteTransactionManager")
    public PedidoCreadoResponse crear(String emailCliente, CrearPedidoRequest request) {
        Pedido pedido = new Pedido();
        pedido.setClienteId(clienteIdDe(emailCliente));
        guardarConDetalle(pedido, request.sucursalId(), request.items());
        return new PedidoCreadoResponse(pedido.getId(), pedido.getTotal(), "PENDIENTE_PAGO");
    }

    /**
     * Crea un pedido de invitado (compra sin registro). Queda sin
     * CLIENTE_ID, así que no suma puntos. Devuelve una sola vez el token
     * de acceso; en la BD solo queda su hash.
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
        guardarConDetalle(pedido, request.sucursalId(), request.items());

        return new PedidoInvitadoCreadoResponse(
                pedido.getId(), pedido.getTotal(), "PENDIENTE_PAGO", token);
    }

    /**
     * Valida la sucursal, relee los precios del menú en lote, calcula el
     * total y guarda el pedido con su detalle.
     */
    private void guardarConDetalle(Pedido pedido, Long sucursalId, List<ItemPedidoRequest> items) {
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

        BigDecimal total = BigDecimal.ZERO;
        var detalles = new java.util.ArrayList<DetallePedido>();

        for (ItemPedidoRequest item : items) {
            MenuItem producto = menuPorProducto.get(item.productoId());
            if (producto == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "El producto " + item.productoId() + " no existe o no está disponible");
            }

            var detalle = new DetallePedido();
            detalle.setProductoId(producto.getProductoId());
            detalle.setCantidad(item.cantidad());
            detalle.setPrecioUnitario(producto.getPrecio());
            detalles.add(detalle);

            total = total.add(producto.getPrecio()
                    .multiply(BigDecimal.valueOf(item.cantidad())));
        }

        pedido.setSucursalId(sucursalId);
        pedido.setTotal(total);
        pedidoRepository.save(pedido);

        for (DetallePedido detalle : detalles) {
            detalle.setPedidoId(pedido.getId());
            detallePedidoRepository.save(detalle);
        }
    }

    /** Registra el pago en línea del pedido (queda PENDIENTE). */
    @Transactional("clienteTransactionManager")
    public void pagar(String emailCliente, Long pedidoId, String metodo) {
        registrarPago(pedidoDelCliente(emailCliente, pedidoId), metodo);
    }

    /** Igual que {@link #pagar}, para un pedido de invitado (acceso por token). */
    @Transactional("clienteTransactionManager")
    public void pagarInvitado(Long pedidoId, String token, String metodo) {
        registrarPago(pedidoDelInvitado(pedidoId, token).pedido(), metodo);
    }

    private void registrarPago(PedidoClienteVista pedido, String metodo) {
        Long pedidoId = pedido.getPedidoId();
        if (!"PENDIENTE_PAGO".equals(pedido.getEstado())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El pedido no está pendiente de pago (estado: " + pedido.getEstado() + ")");
        }
        if (pagoRepository.existsByPedidoId(pedidoId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El pedido ya tiene un pago registrado");
        }

        Pago pago = new Pago();
        pago.setPedidoId(pedidoId);
        pago.setMetodoPago(metodo);
        pago.setMonto(pedido.getTotal());
        try {
            // UQ_PAGOS_PEDIDO es la última línea de defensa cuando dos pestañas
            // intentan pagar el mismo pedido a la vez. Forzamos el INSERT aquí
            // para devolver un 409 útil, en lugar de un 500 al cerrar la
            // transacción.
            pagoRepository.saveAndFlush(pago);
        } catch (DataIntegrityViolationException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El pedido ya tiene un pago registrado", ex);
        }
    }

    /**
     * Confirma el pago del pedido delegando en la pasarela (DIP). Al
     * aprobarse, el trigger TRG_PAGOS_APROBADO de Oracle genera el código
     * de retiro y pasa el pedido a PAGADO; por eso se relee al final.
     */
    public PedidoClienteVista confirmarPago(String emailCliente, Long pedidoId) {
        if (!simulacionHabilitada) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "La confirmación de pago simulada está deshabilitada en este entorno");
        }

        pedidoDelCliente(emailCliente, pedidoId); // valida propiedad
        return aprobarYReleer(pedidoId);
    }

    /** Igual que {@link #confirmarPago}, para un pedido de invitado. */
    public PedidoClienteVista confirmarPagoInvitado(Long pedidoId, String token) {
        if (!simulacionHabilitada) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "La confirmación de pago simulada está deshabilitada en este entorno");
        }

        pedidoDelInvitado(pedidoId, token); // valida el token
        return aprobarYReleer(pedidoId);
    }

    private PedidoClienteVista aprobarYReleer(Long pedidoId) {
        pasarelaPago.aprobarPago(pedidoId);

        // Releer: el trigger ya generó el código de retiro
        return pedidoClienteVistaRepository.findById(pedidoId)
                .orElseThrow(PedidoService::pedidoNoEncontrado);
    }

    /** Inicia el cobro con Stripe; la aprobación llega después por webhook. */
    public StripePaymentIntentResponse iniciarPagoStripe(String emailCliente, Long pedidoId) {
        return stripePaymentService.crearIntent(emailCliente, pedidoId);
    }

    /** Igual que {@link #iniciarPagoStripe}; el recibo va al email del invitado. */
    public StripePaymentIntentResponse iniciarPagoStripeInvitado(Long pedidoId, String token) {
        PedidoInvitado invitado = pedidoDelInvitado(pedidoId, token);
        return stripePaymentService.crearIntent(invitado.pedido(), invitado.email());
    }

    /** Estado del pedido de invitado (para mostrar el código tras pagar). */
    @Transactional(value = "clienteTransactionManager", readOnly = true)
    public PedidoClienteVista pedidoInvitado(Long pedidoId, String token) {
        return pedidoDelInvitado(pedidoId, token).pedido();
    }

    @Transactional(value = "clienteTransactionManager", readOnly = true)
    public List<PedidoClienteVista> misPedidos(String emailCliente) {
        return pedidoClienteVistaRepository
                .findByClienteIdOrderByFechaPedidoDesc(clienteIdDe(emailCliente));
    }

    /**
     * Historial de compras del cliente: solo los pedidos que llegó a pagar
     * (se excluyen los que quedaron en PENDIENTE_PAGO).
     */
    @Transactional(value = "clienteTransactionManager", readOnly = true)
    public List<PedidoClienteVista> historialCompras(String emailCliente) {
        return pedidoClienteVistaRepository
                .findByClienteIdAndEstadoNotOrderByFechaPedidoDesc(
                        clienteIdDe(emailCliente), "PENDIENTE_PAGO");
    }

    @Transactional(value = "clienteTransactionManager", readOnly = true)
    public PedidoDetalleResponse detalle(String emailCliente, Long pedidoId) {
        PedidoClienteVista pedido = pedidoDelCliente(emailCliente, pedidoId);
        return new PedidoDetalleResponse(pedido,
                detallePedidoVistaRepository.findByPedidoIdOrderById(pedidoId));
    }

    // ------------------------------------------------------------

    private Long clienteIdDe(String email) {
        return clienteAuthRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Cliente no encontrado"))
                .getId();
    }

    /** Devuelve el pedido solo si pertenece al cliente autenticado. */
    private PedidoClienteVista pedidoDelCliente(String email, Long pedidoId) {
        PedidoClienteVista pedido = pedidoClienteVistaRepository.findById(pedidoId)
                .orElseThrow(PedidoService::pedidoNoEncontrado);
        // clienteIdDe(...) va primero: los pedidos de invitado y de mostrador
        // tienen CLIENTE_ID NULL y no deben dar NullPointerException (500).
        if (!clienteIdDe(email).equals(pedido.getClienteId())) {
            throw pedidoNoEncontrado(); // 404: no revelar pedidos ajenos
        }
        return pedido;
    }

    /** Pedido de invitado ya validado, con el email para el recibo. */
    record PedidoInvitado(PedidoClienteVista pedido, String email) {
    }

    /**
     * Devuelve el pedido solo si es de invitado y el token coincide con el
     * hash guardado. Cualquier fallo es 404, igual que con un pedido ajeno:
     * no se revela si el pedido existe.
     */
    PedidoInvitado pedidoDelInvitado(Long pedidoId, String token) {
        PedidoInvitadoAcceso acceso = pedidoInvitadoAccesoRepository.findById(pedidoId)
                .orElseThrow(PedidoService::pedidoNoEncontrado);
        if (!TokenInvitado.coincide(token, acceso.getTokenInvitadoHash())) {
            throw pedidoNoEncontrado();
        }
        PedidoClienteVista pedido = pedidoClienteVistaRepository.findById(pedidoId)
                .orElseThrow(PedidoService::pedidoNoEncontrado);
        return new PedidoInvitado(pedido, acceso.getInvitadoEmail());
    }

    private static ResponseStatusException pedidoNoEncontrado() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido no encontrado");
    }
}
