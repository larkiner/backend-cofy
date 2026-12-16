package com.cafeteria.api.pedido;

import com.cafeteria.api.menu.MenuItem;
import com.cafeteria.api.menu.MenuRepository;
import com.cafeteria.api.pedido.dto.CrearPedidoRequest;
import com.cafeteria.api.pedido.dto.ItemPedidoRequest;
import com.cafeteria.api.sucursal.SucursalActiva;
import com.cafeteria.api.sucursal.SucursalActivaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Integridad y abuso en el alta de pedidos: el precio sale siempre de la BD, un cliente no
 * puede acumular pedidos pendientes sin límite y los listados llevan tope. Sin Oracle.
 */
class PedidoServiceSeguridadTests {

    private static final String EMAIL = "ana@ejemplo.com";

    private final PedidoRepository pedidos = mock(PedidoRepository.class);
    private final DetallePedidoRepository detalles = mock(DetallePedidoRepository.class);
    private final PedidoClienteVistaRepository vistas = mock(PedidoClienteVistaRepository.class);
    private final MenuRepository menu = mock(MenuRepository.class);
    private final SucursalActivaRepository sucursales = mock(SucursalActivaRepository.class);
    private final PedidosDelCliente delCliente = mock(PedidosDelCliente.class);
    private final PedidoService servicio = new PedidoService(pedidos, detalles,
            mock(DetallePedidoVistaRepository.class), vistas, menu, sucursales, delCliente,
            mock(PedidosDelInvitado.class));

    private static CrearPedidoRequest pedidoDeUnProducto(int cantidad) {
        return new CrearPedidoRequest(1L, List.of(new ItemPedidoRequest(10L, cantidad)));
    }

    private void prepararMenu(BigDecimal precio) {
        when(delCliente.clienteIdDe(EMAIL)).thenReturn(5L);
        when(sucursales.findById(1L)).thenReturn(Optional.of(mock(SucursalActiva.class)));
        MenuItem item = mock(MenuItem.class);
        when(item.getProductoId()).thenReturn(10L);
        when(item.getPrecio()).thenReturn(precio);
        when(menu.findAllById(any())).thenReturn(List.of(item));
        when(pedidos.save(any())).thenAnswer(i -> {
            Pedido p = i.getArgument(0);
            p.setId(99L);
            return p;
        });
    }

    @Test
    void elTotalSeCalculaConElPrecioDeLaBaseNoConElDelCliente() {
        prepararMenu(new BigDecimal("4500"));

        var respuesta = servicio.crear(EMAIL, pedidoDeUnProducto(3));

        assertThat(respuesta.total()).isEqualByComparingTo("13500");
    }

    @Test
    void unProductoInexistenteONoDisponibleSeRechazaSinCrearElPedido() {
        prepararMenu(new BigDecimal("4500"));
        when(menu.findAllById(any())).thenReturn(List.of());

        assertThatThrownBy(() -> servicio.crear(EMAIL, pedidoDeUnProducto(1)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        verify(pedidos, never()).save(any());
    }

    @Test
    void conElTopeDePendientesAlcanzadoNoSeCreaOtroPedido() {
        prepararMenu(new BigDecimal("4500"));
        ReflectionTestUtils.setField(servicio, "maxPendientesPorCliente", 10);
        when(vistas.countByClienteIdAndEstado(5L, "PENDIENTE_PAGO")).thenReturn(10L);

        assertThatThrownBy(() -> servicio.crear(EMAIL, pedidoDeUnProducto(1)))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getReason()).contains("pendientes de pago");
                });
        verify(pedidos, never()).save(any());
    }

    @Test
    void porDebajoDelTopeElPedidoSeCrea() {
        prepararMenu(new BigDecimal("4500"));
        ReflectionTestUtils.setField(servicio, "maxPendientesPorCliente", 10);
        when(vistas.countByClienteIdAndEstado(5L, "PENDIENTE_PAGO")).thenReturn(9L);

        assertThat(servicio.crear(EMAIL, pedidoDeUnProducto(1)).pedidoId()).isEqualTo(99L);
    }

    @Test
    void losListadosDelClienteSePidenConTope() {
        when(delCliente.clienteIdDe(EMAIL)).thenReturn(5L);

        servicio.misPedidos(EMAIL);
        servicio.historialCompras(EMAIL);

        var captor = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        verify(vistas).findByClienteIdOrderByFechaPedidoDesc(anyLong(), captor.capture());
        assertThat(captor.getValue().getPageSize()).isEqualTo(PedidoService.MAX_FILAS_LISTADO);
        verify(vistas).findByClienteIdAndEstadoNotOrderByFechaPedidoDesc(anyLong(), any(), any(Pageable.class));
    }
}
