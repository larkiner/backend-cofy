package com.cafeteria.api.pedido;

import com.cafeteria.api.menu.MenuItem;
import com.cafeteria.api.menu.MenuRepository;
import com.cafeteria.api.pedido.dto.ContactoInvitadoRequest;
import com.cafeteria.api.pedido.dto.CrearPedidoInvitadoRequest;
import com.cafeteria.api.pedido.dto.ItemPedidoRequest;
import com.cafeteria.api.sucursal.SucursalActiva;
import com.cafeteria.api.sucursal.SucursalActivaRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PedidoServiceInvitadoTests {

    @Mock PedidoRepository pedidoRepository;
    @Mock DetallePedidoRepository detallePedidoRepository;
    @Mock DetallePedidoVistaRepository detallePedidoVistaRepository;
    @Mock PagoRepository pagoRepository;
    @Mock PedidoClienteVistaRepository pedidoClienteVistaRepository;
    @Mock MenuRepository menuRepository;
    @Mock SucursalActivaRepository sucursalActivaRepository;
    @Mock PedidosDelCliente pedidosDelCliente;
    @Mock PedidoInvitadoAccesoRepository pedidoInvitadoAccesoRepository;
    @Mock PasarelaPago pasarelaPago;
    @Mock PasarelaCobroOnline pasarelaCobroOnline;

    PedidoService service;
    PagoPedidoService pagos;

    @BeforeEach
    void armar() {
        var invitados = new PedidosDelInvitado(pedidoInvitadoAccesoRepository, pedidoClienteVistaRepository);
        service = new PedidoService(pedidoRepository, detallePedidoRepository, detallePedidoVistaRepository,
                pedidoClienteVistaRepository, menuRepository, sucursalActivaRepository,
                pedidosDelCliente, invitados);
        pagos = new PagoPedidoService(pagoRepository, pedidoClienteVistaRepository, pedidosDelCliente,
                invitados, pasarelaPago, pasarelaCobroOnline);
    }

    @Test
    void crearInvitadoGuardaPedidoSinClienteYSoloElHashDelToken() {
        SucursalActiva sucursal = mock(SucursalActiva.class);
        when(sucursalActivaRepository.findById(1L)).thenReturn(Optional.of(sucursal));
        MenuItem cafe = mock(MenuItem.class);
        when(cafe.getProductoId()).thenReturn(10L);
        when(cafe.getPrecio()).thenReturn(new BigDecimal("6500"));
        when(menuRepository.findAllById(List.of(10L))).thenReturn(List.of(cafe));

        var request = new CrearPedidoInvitadoRequest(1L,
                List.of(new ItemPedidoRequest(10L, 2)),
                new ContactoInvitadoRequest(" Ana ", "ana@correo.com", null));

        var respuesta = service.crearInvitado(request);

        ArgumentCaptor<Pedido> guardado = ArgumentCaptor.forClass(Pedido.class);
        verify(pedidoRepository).save(guardado.capture());
        Pedido pedido = guardado.getValue();
        assertThat(pedido.getClienteId()).isNull();
        assertThat(pedido.getInvitadoNombre()).isEqualTo("Ana");
        assertThat(pedido.getInvitadoEmail()).isEqualTo("ana@correo.com");
        assertThat(pedido.getTotal()).isEqualByComparingTo("13000");
        assertThat(respuesta.tokenInvitado()).isNotBlank();
        assertThat(pedido.getTokenInvitadoHash())
                .isEqualTo(TokenInvitado.hash(respuesta.tokenInvitado()))
                .isNotEqualTo(respuesta.tokenInvitado());
        verify(pedidosDelCliente, never()).clienteIdDe(any());
    }

    @Test
    void conTokenEquivocadoElPedidoDeInvitadoEs404() {
        PedidoInvitadoAcceso acceso = acceso(TokenInvitado.hash("token-bueno"));
        when(pedidoInvitadoAccesoRepository.findById(5L)).thenReturn(Optional.of(acceso));

        assertThatThrownBy(() -> pagos.pagarInvitado(5L, "token-malo", "PSE"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        verify(pagoRepository, never()).saveAndFlush(any());
    }

    @Test
    void unPedidoDeClienteRegistradoNoSeAbrePorLaRutaDeInvitado() {
        // La vista de acceso solo lista pedidos con CLIENTE_ID NULL.
        when(pedidoInvitadoAccesoRepository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.pedidoInvitado(7L, "cualquier-token"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void conTokenCorrectoRegistraElPago() {
        String token = TokenInvitado.generar();
        PedidoInvitadoAcceso acceso = acceso(TokenInvitado.hash(token));
        when(pedidoInvitadoAccesoRepository.findById(5L)).thenReturn(Optional.of(acceso));
        PedidoClienteVista vista = mock(PedidoClienteVista.class);
        when(vista.getEstado()).thenReturn("PENDIENTE_PAGO");
        when(vista.getTotal()).thenReturn(new BigDecimal("13000"));
        when(pedidoClienteVistaRepository.findById(5L)).thenReturn(Optional.of(vista));

        pagos.pagarInvitado(5L, token, "PSE");

        ArgumentCaptor<Pago> pago = ArgumentCaptor.forClass(Pago.class);
        verify(pagoRepository).saveAndFlush(pago.capture());
        assertThat(pago.getValue().getPedidoId()).isEqualTo(5L);
        assertThat(pago.getValue().getMetodoPago()).isEqualTo("PSE");
    }

    private static PedidoInvitadoAcceso acceso(String hash) {
        PedidoInvitadoAcceso acceso = mock(PedidoInvitadoAcceso.class);
        when(acceso.getTokenInvitadoHash()).thenReturn(hash);
        return acceso;
    }
}
