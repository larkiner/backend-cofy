package com.cafeteria.api.pedido;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * Pagos de los pedidos del cliente. Depende de abstracciones
 * ({@link PasarelaPago} y {@link PasarelaCobroOnline}), no de una pasarela
 * concreta: cambiar de simulación a una pasarela real, o de proveedor de
 * tarjeta, no obliga a tocar esta clase. Aquí viven las reglas del negocio del
 * pago (de quién es el pedido, en qué estado debe estar, un solo pago por
 * pedido); las pasarelas solo hablan con su proveedor.
 */
@Service
@RequiredArgsConstructor
public class PagoPedidoService {

    private static final String METODO_TARJETA = "TARJETA";

    private final PagoRepository pagoRepository;
    private final PedidoClienteVistaRepository pedidoClienteVistaRepository;
    private final PedidosDelCliente pedidosDelCliente;
    private final PedidosDelInvitado pedidosDelInvitado;
    private final PasarelaPago pasarelaPago;
    private final PasarelaCobroOnline pasarelaCobroOnline;

    /**
     * Si false, el cliente NO puede autoconfirmar su pago (endpoint solo
     * de desarrollo). En producción debe ir en false: la aprobación real
     * llega por webhook de la pasarela, no desde el cliente.
     */
    @Value("${app.pagos.simulacion-habilitada:false}")
    private boolean simulacionHabilitada;

    /** Registra el pago en línea del pedido (queda PENDIENTE). */
    @Transactional("clienteTransactionManager")
    public void pagar(String emailCliente, Long pedidoId, String metodo) {
        registrarPago(pedidosDelCliente.pedidoDelCliente(emailCliente, pedidoId), pedidoId, metodo);
    }

    /** Igual que {@link #pagar}, para un pedido de invitado (acceso por token). */
    @Transactional("clienteTransactionManager")
    public void pagarInvitado(Long pedidoId, String token, String metodo) {
        registrarPago(pedidosDelInvitado.pedidoDelInvitado(pedidoId, token).pedido(), pedidoId, metodo);
    }

    private void registrarPago(PedidoClienteVista pedido, Long pedidoId, String metodo) {
        exigirPendienteDePago(pedido);
        if (pagoRepository.existsByPedidoId(pedidoId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El pedido ya tiene un pago registrado");
        }

        Pago pago = nuevoPago(pedidoId, metodo, pedido.getTotal());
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
     * Confirma el pago del pedido delegando en la pasarela. Al aprobarse,
     * el trigger TRG_PAGOS_APROBADO de Oracle genera el código de retiro y
     * pasa el pedido a PAGADO; por eso se relee al final.
     */
    public PedidoClienteVista confirmarPago(String emailCliente, Long pedidoId) {
        exigirSimulacion();
        pedidosDelCliente.pedidoDelCliente(emailCliente, pedidoId); // valida propiedad
        return aprobarYReleer(pedidoId);
    }

    /** Igual que {@link #confirmarPago}, para un pedido de invitado. */
    public PedidoClienteVista confirmarPagoInvitado(Long pedidoId, String token) {
        exigirSimulacion();
        pedidosDelInvitado.pedidoDelInvitado(pedidoId, token); // valida el token
        return aprobarYReleer(pedidoId);
    }

    private void exigirSimulacion() {
        if (!simulacionHabilitada) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "La confirmación de pago simulada está deshabilitada en este entorno");
        }
    }

    private PedidoClienteVista aprobarYReleer(Long pedidoId) {
        pasarelaPago.aprobarPago(pedidoId);

        // Releer: el trigger ya generó el código de retiro
        return pedidoClienteVistaRepository.findById(pedidoId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Pedido no encontrado"));
    }

    /**
     * Inicia el cobro con tarjeta (o recupera el que ya se inició); la
     * aprobación llega después por webhook.
     *
     * Deliberadamente SIN transacción de BD envolvente: la llamada HTTP a la
     * pasarela no debe mantener abierta una transacción (ni una conexión del
     * pool). Cada acceso a datos usa la transacción propia de su repositorio, y
     * la unicidad de UQ_PAGOS_PEDIDO decide qué solicitud simultánea continúa.
     */
    public CobroOnline iniciarPagoEnLinea(String emailCliente, Long pedidoId) {
        pasarelaCobroOnline.verificarDisponible();
        PedidoClienteVista pedido = pedidosDelCliente.pedidoDelCliente(emailCliente, pedidoId);
        return cobrarEnLinea(pedido, pedidoId, emailCliente);
    }

    /** Igual que {@link #iniciarPagoEnLinea}; el recibo va al email del invitado. */
    public CobroOnline iniciarPagoEnLineaInvitado(Long pedidoId, String token) {
        pasarelaCobroOnline.verificarDisponible();
        var invitado = pedidosDelInvitado.pedidoDelInvitado(pedidoId, token);
        return cobrarEnLinea(invitado.pedido(), pedidoId, invitado.email());
    }

    private CobroOnline cobrarEnLinea(PedidoClienteVista pedido, Long pedidoId, String emailRecibo) {
        exigirPendienteDePago(pedido);

        Optional<Pago> existente = pagoRepository.findByPedidoId(pedidoId);
        if (existente.isPresent()) {
            return pasarelaCobroOnline.recuperarCobro(existente.get().getReferenciaTransaccion())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "El pedido ya tiene un pago registrado"));
        }

        CobroOnline cobro = pasarelaCobroOnline.crearCobro(pedidoId, pedido.getTotal(), emailRecibo);
        Pago pago = nuevoPago(pedidoId, METODO_TARJETA, pedido.getTotal());
        pago.setReferenciaTransaccion(cobro.referencia());
        try {
            pagoRepository.saveAndFlush(pago);
        } catch (DataIntegrityViolationException ex) {
            // Dos clics simultáneos obtienen el mismo cobro de la pasarela (clave
            // de idempotencia). La fila única local decide cuál solicitud guarda
            // el pago; la otra devuelve el cobro del pago que ganó.
            Pago ganador = pagoRepository.findByPedidoId(pedidoId).orElseThrow(() -> ex);
            return pasarelaCobroOnline.recuperarCobro(ganador.getReferenciaTransaccion())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                            "El pedido no tiene un cobro en línea reutilizable", ex));
        }
        return cobro;
    }

    private static void exigirPendienteDePago(PedidoClienteVista pedido) {
        if (!EstadoPedido.PENDIENTE_PAGO.es(pedido.getEstado())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "El pedido no está pendiente de pago (estado: " + pedido.getEstado() + ")");
        }
    }

    private static Pago nuevoPago(Long pedidoId, String metodo, BigDecimal monto) {
        Pago pago = new Pago();
        pago.setPedidoId(pedidoId);
        pago.setMetodoPago(metodo);
        pago.setMonto(monto);
        return pago;
    }
}
