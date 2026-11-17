package com.cafeteria.api.interno.pedido;

import com.cafeteria.api.interno.pedido.dto.ItemTablero;
import com.cafeteria.api.interno.pedido.dto.PedidoTableroResponse;
import com.cafeteria.api.interno.trabajador.ResolutorTrabajador;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Máquina de estados del tablero y entrega por código de retiro. Sin Oracle. */
class PedidoInternoServiceTests {

    private final PedidoInternoRepository repo = mock(PedidoInternoRepository.class);
    private final ResolutorTrabajador trabajador = mock(ResolutorTrabajador.class);
    private final PedidoEmpleadoVistaRepository vista = mock(PedidoEmpleadoVistaRepository.class);
    private final DetalleTableroRepository detalles = mock(DetalleTableroRepository.class);
    private final PedidoInternoService servicio = new PedidoInternoService(
            repo, vista, detalles, trabajador);

    private PedidoInterno pedidoEn(String estado) {
        PedidoInterno pedido = new PedidoInterno();
        pedido.setEstado(estado);
        when(repo.findByIdForUpdate(3L)).thenReturn(Optional.of(pedido));
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        return pedido;
    }

    private static void esperarEstado(Runnable accion, int estado) {
        assertThatThrownBy(accion::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(estado));
    }

    // ----------------------- cambiarEstado -----------------------

    @Test
    void pagadoPasaAEnPreparacion() {
        pedidoEn("PAGADO");

        assertThat(servicio.cambiarEstado(3L, "EN_PREPARACION").getEstado()).isEqualTo("EN_PREPARACION");
    }

    @Test
    void enPreparacionPasaAListo() {
        pedidoEn("EN_PREPARACION");

        assertThat(servicio.cambiarEstado(3L, "LISTO").getEstado()).isEqualTo("LISTO");
    }

    @Test
    void noSePuedeSaltarDePagadoAListo() {
        pedidoEn("PAGADO");

        assertThatThrownBy(() -> servicio.cambiarEstado(3L, "LISTO"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getReason()).isEqualTo("Transición no permitida: PAGADO -> LISTO");
                });
        verify(repo, never()).save(any());
    }

    @Test
    void noSeRetrocedeNiSeSalePorElTablero() {
        pedidoEn("LISTO");
        esperarEstado(() -> servicio.cambiarEstado(3L, "EN_PREPARACION"), 409);

        pedidoEn("ENTREGADO");
        esperarEstado(() -> servicio.cambiarEstado(3L, "LISTO"), 409);

        pedidoEn("PENDIENTE_PAGO");
        esperarEstado(() -> servicio.cambiarEstado(3L, "EN_PREPARACION"), 409);
    }

    @Test
    void unEstadoDesconocidoEnLaBdDa409EnVezDeFallar() {
        pedidoEn("RARO");

        esperarEstado(() -> servicio.cambiarEstado(3L, "LISTO"), 409);
    }

    @Test
    void unPedidoInexistenteDa404() {
        when(repo.findByIdForUpdate(3L)).thenReturn(Optional.empty());

        esperarEstado(() -> servicio.cambiarEstado(3L, "LISTO"), 404);
    }

    // ----------------------- entregar -----------------------

    private PedidoInterno pedidoPorCodigoEn(String estado) {
        PedidoInterno pedido = new PedidoInterno();
        pedido.setEstado(estado);
        when(repo.findByCodigoRetiroForUpdate("AB12CD")).thenReturn(Optional.of(pedido));
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(trabajador.idDe("caja@ejemplo.com")).thenReturn(11L);
        return pedido;
    }

    @Test
    void entregaNormalizandoElCodigoYRegistraAlTrabajador() {
        pedidoPorCodigoEn("LISTO");

        PedidoInterno entregado = servicio.entregar("  ab12cd ", "caja@ejemplo.com");

        assertThat(entregado.getEstado()).isEqualTo("ENTREGADO");
        assertThat(entregado.getTrabajadorId()).isEqualTo(11L);
        assertThat(entregado.getFechaEntrega()).isNotNull();
    }

    @Test
    void sePuedeEntregarUnPedidoPagadoOEnPreparacion() {
        pedidoPorCodigoEn("PAGADO");
        assertThat(servicio.entregar("AB12CD", "caja@ejemplo.com").getEstado()).isEqualTo("ENTREGADO");

        pedidoPorCodigoEn("EN_PREPARACION");
        assertThat(servicio.entregar("AB12CD", "caja@ejemplo.com").getEstado()).isEqualTo("ENTREGADO");
    }

    @Test
    void noSeEntregaLoPendienteDePagoNiLoYaEntregadoNiLoCancelado() {
        for (String estado : new String[]{"PENDIENTE_PAGO", "ENTREGADO", "CANCELADO"}) {
            pedidoPorCodigoEn(estado);

            assertThatThrownBy(() -> servicio.entregar("AB12CD", "caja@ejemplo.com"))
                    .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                        assertThat(e.getStatusCode().value()).isEqualTo(409);
                        assertThat(e.getReason())
                                .isEqualTo("El pedido no se puede entregar (estado: " + estado + ")");
                    });
        }
        verify(repo, never()).save(any());
    }

    @Test
    void unCodigoInexistenteDa404() {
        when(repo.findByCodigoRetiroForUpdate("ZZ")).thenReturn(Optional.empty());

        esperarEstado(() -> servicio.entregar("zz", "caja@ejemplo.com"), 404);
    }

    // ----------------------- tablero con ítems -----------------------

    private static PedidoEmpleadoVista fila(long id, String estado) {
        // La vista es de solo lectura (sin setters): se rellena por reflexión.
        PedidoEmpleadoVista f = new PedidoEmpleadoVista();
        org.springframework.test.util.ReflectionTestUtils.setField(f, "pedidoId", id);
        org.springframework.test.util.ReflectionTestUtils.setField(f, "estado", estado);
        return f;
    }

    @Test
    void losPedidosActivosTraenSusItemsEnOrden() {
        when(vista.findAllByOrderByFechaPedidoDesc(any())).thenReturn(List.of(
                fila(1L, "PAGADO"), fila(2L, "EN_PREPARACION"), fila(3L, "LISTO")));
        when(detalles.lineasDePedidos(anyCollection())).thenReturn(List.of(
                new LineaTablero(1L, "Cappuccino", 2),
                new LineaTablero(1L, "Pan de Bono", 1),
                new LineaTablero(2L, "Tinto", 3),
                new LineaTablero(3L, "Brownie", 1)));

        List<PedidoTableroResponse> respuesta = servicio.tablero(null, null);

        assertThat(respuesta).hasSize(3);
        assertThat(respuesta.get(0).items()).containsExactly(
                new ItemTablero("Cappuccino", 2), new ItemTablero("Pan de Bono", 1));
        assertThat(respuesta.get(1).items()).containsExactly(new ItemTablero("Tinto", 3));
        assertThat(respuesta.get(2).items()).containsExactly(new ItemTablero("Brownie", 1));
    }

    @Test
    void losPedidosNoActivosTraenListaVaciaYSuIdNoVaEnLaConsulta() {
        when(vista.findAllByOrderByFechaPedidoDesc(any())).thenReturn(List.of(
                fila(1L, "PAGADO"), fila(2L, "ENTREGADO"), fila(3L, "CANCELADO"), fila(4L, "PENDIENTE_PAGO")));
        when(detalles.lineasDePedidos(anyCollection()))
                .thenReturn(List.of(new LineaTablero(1L, "Tinto", 1)));

        List<PedidoTableroResponse> respuesta = servicio.tablero(null, null);

        assertThat(respuesta.get(0).items()).hasSize(1);
        assertThat(respuesta.get(1).items()).isEmpty();
        assertThat(respuesta.get(2).items()).isEmpty();
        assertThat(respuesta.get(3).items()).isEmpty();
        org.mockito.ArgumentCaptor<java.util.Collection<Long>> ids =
                org.mockito.ArgumentCaptor.forClass(java.util.Collection.class);
        verify(detalles).lineasDePedidos(ids.capture());
        assertThat(ids.getValue()).containsExactly(1L);
    }

    @Test
    void sinPedidosActivosNoSeConsultanLasLineas() {
        when(vista.findByEstadoOrderByFechaPedidoAsc(eq("ENTREGADO"), any())).thenReturn(List.of(
                fila(5L, "ENTREGADO"), fila(6L, "ENTREGADO")));

        List<PedidoTableroResponse> respuesta = servicio.tablero("ENTREGADO", null);

        assertThat(respuesta).hasSize(2);
        verify(detalles, never()).lineasDePedidos(anyCollection());
    }

    @Test
    void elTableroConservaElOrdenDeLasFilas() {
        when(vista.findByEstadoOrderByFechaPedidoAsc(eq("PAGADO"), any())).thenReturn(List.of(
                fila(9L, "PAGADO"), fila(4L, "PAGADO"), fila(7L, "PAGADO")));
        when(detalles.lineasDePedidos(anyCollection())).thenReturn(List.of());

        List<PedidoTableroResponse> respuesta = servicio.tablero("PAGADO", null);

        assertThat(respuesta).extracting(PedidoTableroResponse::pedidoId).containsExactly(9L, 4L, 7L);
        assertThat(respuesta).allSatisfy(r -> assertThat(r.items()).isEmpty());
    }
}
