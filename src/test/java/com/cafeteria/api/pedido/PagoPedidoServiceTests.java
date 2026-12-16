package com.cafeteria.api.pedido;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Reglas del pago del pedido, con una pasarela simulada: demuestran que
 * {@link PagoPedidoService} funciona con cualquier {@link PasarelaCobroOnline}
 * y que las reglas no viven en el proveedor. Sin Oracle.
 */
class PagoPedidoServiceTests {

    private static final String EMAIL = "ana@ejemplo.com";
    private static final BigDecimal TOTAL = new BigDecimal("25000");

    private final PagoRepository pagos = mock(PagoRepository.class);
    private final PedidoClienteVistaRepository vistas = mock(PedidoClienteVistaRepository.class);
    private final PedidosDelCliente delCliente = mock(PedidosDelCliente.class);
    private final PasarelaPago pasarelaPago = mock(PasarelaPago.class);
    private final PasarelaCobroOnline pasarela = mock(PasarelaCobroOnline.class);
    private final PagoPedidoService servicio =
            new PagoPedidoService(pagos, vistas, delCliente, mock(PedidosDelInvitado.class),
                    pasarelaPago, pasarela);

    private PedidoClienteVista pedido(String estado) {
        PedidoClienteVista pedido = mock(PedidoClienteVista.class);
        when(pedido.getEstado()).thenReturn(estado);
        when(pedido.getTotal()).thenReturn(TOTAL);
        when(delCliente.pedidoDelCliente(EMAIL, 7L)).thenReturn(pedido);
        return pedido;
    }

    private static Pago pagoConReferencia(String referencia) {
        Pago pago = new Pago();
        pago.setReferenciaTransaccion(referencia);
        return pago;
    }

    private static void esperarEstado(Runnable accion, HttpStatus estado) {
        assertThatThrownBy(accion::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(estado.value()));
    }

    // ----------------------- iniciarPagoEnLinea -----------------------

    @Test
    void creaElCobroYGuardaElPagoConSuReferencia() {
        pedido("PENDIENTE_PAGO");
        when(pagos.findByPedidoId(7L)).thenReturn(Optional.empty());
        var cobro = new CobroOnline("secreto", "ref-1");
        when(pasarela.crearCobro(7L, TOTAL, EMAIL)).thenReturn(cobro);

        CobroOnline resultado = servicio.iniciarPagoEnLinea(EMAIL, 7L);

        assertThat(resultado).isEqualTo(cobro);
        ArgumentCaptor<Pago> guardado = ArgumentCaptor.forClass(Pago.class);
        verify(pagos).saveAndFlush(guardado.capture());
        assertThat(guardado.getValue().getPedidoId()).isEqualTo(7L);
        assertThat(guardado.getValue().getMetodoPago()).isEqualTo("TARJETA");
        assertThat(guardado.getValue().getMonto()).isEqualByComparingTo(TOTAL);
        assertThat(guardado.getValue().getReferenciaTransaccion()).isEqualTo("ref-1");
    }

    @Test
    void unPedidoQueNoEstaPendienteDa409SinTocarLaPasarela() {
        pedido("PAGADO");

        esperarEstado(() -> servicio.iniciarPagoEnLinea(EMAIL, 7L), HttpStatus.CONFLICT);

        verify(pasarela, never()).crearCobro(anyLong(), any(), anyString());
        verify(pagos, never()).saveAndFlush(any());
    }

    @Test
    void siYaHayUnPagoDeLaPasarelaDevuelveElMismoCobroSinCrearOtro() {
        pedido("PENDIENTE_PAGO");
        when(pagos.findByPedidoId(7L)).thenReturn(Optional.of(pagoConReferencia("ref-1")));
        var cobro = new CobroOnline("secreto", "ref-1");
        when(pasarela.recuperarCobro("ref-1")).thenReturn(Optional.of(cobro));

        assertThat(servicio.iniciarPagoEnLinea(EMAIL, 7L)).isEqualTo(cobro);

        verify(pasarela, never()).crearCobro(anyLong(), any(), anyString());
        verify(pagos, never()).saveAndFlush(any());
    }

    @Test
    void siElPagoExistenteNoEsDeLaPasarelaDa409() {
        pedido("PENDIENTE_PAGO");
        when(pagos.findByPedidoId(7L)).thenReturn(Optional.of(pagoConReferencia("SIM-123")));
        when(pasarela.recuperarCobro("SIM-123")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servicio.iniciarPagoEnLinea(EMAIL, 7L))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getReason()).isEqualTo("El pedido ya tiene un pago registrado");
                });
        verify(pasarela, never()).crearCobro(anyLong(), any(), anyString());
    }

    @Test
    void ante2ClicsSimultaneosDevuelveElCobroDelPagoQueGano() {
        pedido("PENDIENTE_PAGO");
        var ganador = pagoConReferencia("ref-1");
        when(pagos.findByPedidoId(7L)).thenReturn(Optional.empty(), Optional.of(ganador));
        when(pasarela.crearCobro(7L, TOTAL, EMAIL)).thenReturn(new CobroOnline("s", "ref-1"));
        when(pagos.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("UQ_PAGOS_PEDIDO"));
        var recuperado = new CobroOnline("secreto", "ref-1");
        when(pasarela.recuperarCobro("ref-1")).thenReturn(Optional.of(recuperado));

        assertThat(servicio.iniciarPagoEnLinea(EMAIL, 7L)).isEqualTo(recuperado);
    }

    @Test
    void siLaPasarelaNoEstaDisponibleNoSeConsultaLaBd() {
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "no configurada"))
                .when(pasarela).verificarDisponible();

        esperarEstado(() -> servicio.iniciarPagoEnLinea(EMAIL, 7L), HttpStatus.SERVICE_UNAVAILABLE);

        verifyNoInteractions(delCliente, pagos);
    }

    // ----------------------- pagar -----------------------

    @Test
    void pagarRegistraUnPagoConElMetodoElegido() {
        pedido("PENDIENTE_PAGO");
        when(pagos.existsByPedidoId(7L)).thenReturn(false);

        servicio.pagar(EMAIL, 7L, "PSE");

        ArgumentCaptor<Pago> guardado = ArgumentCaptor.forClass(Pago.class);
        verify(pagos).saveAndFlush(guardado.capture());
        assertThat(guardado.getValue().getMetodoPago()).isEqualTo("PSE");
        assertThat(guardado.getValue().getMonto()).isEqualByComparingTo(TOTAL);
        assertThat(guardado.getValue().getReferenciaTransaccion()).isNull();
    }

    @Test
    void pagarUnPedidoQueNoEstaPendienteDa409() {
        pedido("CANCELADO");

        esperarEstado(() -> servicio.pagar(EMAIL, 7L, "PSE"), HttpStatus.CONFLICT);

        verify(pagos, never()).saveAndFlush(any());
    }

    @Test
    void pagarUnPedidoQueYaTienePagoDa409() {
        pedido("PENDIENTE_PAGO");
        when(pagos.existsByPedidoId(7L)).thenReturn(true);

        esperarEstado(() -> servicio.pagar(EMAIL, 7L, "PSE"), HttpStatus.CONFLICT);
    }

    // ----------------------- confirmarPago -----------------------

    @Test
    void confirmarPagoEstaProhibidoSiLaSimulacionNoEstaHabilitada() {
        esperarEstado(() -> servicio.confirmarPago(EMAIL, 7L), HttpStatus.FORBIDDEN);

        verifyNoInteractions(pasarelaPago);
    }

    @Test
    void confirmarPagoDelegaEnLaPasarelaYRelee() {
        ReflectionTestUtils.setField(servicio, "simulacionHabilitada", true);
        pedido("PENDIENTE_PAGO");
        PedidoClienteVista pagado = mock(PedidoClienteVista.class);
        when(vistas.findById(7L)).thenReturn(Optional.of(pagado));

        assertThat(servicio.confirmarPago(EMAIL, 7L)).isSameAs(pagado);
        verify(pasarelaPago).aprobarPago(7L);
    }
}
