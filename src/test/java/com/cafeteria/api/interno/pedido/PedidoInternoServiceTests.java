package com.cafeteria.api.interno.pedido;

import com.cafeteria.api.interno.trabajador.ResolutorTrabajador;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Máquina de estados del tablero y entrega por código de retiro. Sin Oracle. */
class PedidoInternoServiceTests {

    private final PedidoInternoRepository repo = mock(PedidoInternoRepository.class);
    private final ResolutorTrabajador trabajador = mock(ResolutorTrabajador.class);
    private final PedidoInternoService servicio = new PedidoInternoService(
            repo, mock(PedidoEmpleadoVistaRepository.class), trabajador);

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
}
