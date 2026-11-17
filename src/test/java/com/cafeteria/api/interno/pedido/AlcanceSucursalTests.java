package com.cafeteria.api.interno.pedido;

import com.cafeteria.api.interno.trabajador.ResolutorTrabajador;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * RUT-01: BARISTA y CAJERO solo ven y operan los pedidos de su sucursal; SUPERVISOR y
 * ADMIN ven todas. Sin Oracle.
 */
class AlcanceSucursalTests {

    private final ResolutorTrabajador trabajador = mock(ResolutorTrabajador.class);

    private static Authentication como(String email, String rol) {
        return new UsernamePasswordAuthenticationToken(email, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol)));
    }

    // ------------------------- quién queda limitado -------------------------

    @Test
    void baristaYCajeroQuedanLimitadosASuSucursal() {
        when(trabajador.sucursalIdDe("luis@cafe.com")).thenReturn(2L);
        AlcanceSucursal alcance = new AlcanceSucursal(trabajador, true);

        assertThat(alcance.sucursalPermitida(como("luis@cafe.com", "BARISTA"))).isEqualTo(2L);
        assertThat(alcance.sucursalPermitida(como("luis@cafe.com", "CAJERO"))).isEqualTo(2L);
    }

    @Test
    void supervisorYAdminVenTodasLasSucursales() {
        AlcanceSucursal alcance = new AlcanceSucursal(trabajador, true);

        assertThat(alcance.sucursalPermitida(como("jefe@cafe.com", "SUPERVISOR"))).isNull();
        assertThat(alcance.sucursalPermitida(como("admin@cafe.com", "ADMIN"))).isNull();
        verify(trabajador, never()).sucursalIdDe(any());
    }

    @Test
    void conLaRestriccionApagadaNadieQuedaLimitado() {
        AlcanceSucursal alcance = new AlcanceSucursal(trabajador, false);

        assertThat(alcance.sucursalPermitida(como("luis@cafe.com", "BARISTA"))).isNull();
    }

    // ------------------------- el servicio lo aplica -------------------------

    private final PedidoInternoRepository repo = mock(PedidoInternoRepository.class);
    private final PedidoEmpleadoVistaRepository vista = mock(PedidoEmpleadoVistaRepository.class);
    private final PedidoInternoService servicio = new PedidoInternoService(
            repo, vista, mock(DetalleTableroRepository.class), trabajador);

    private PedidoInterno pedidoDeSucursal(long sucursal, String estado) {
        PedidoInterno p = new PedidoInterno();
        p.setSucursalId(sucursal);
        p.setEstado(estado);
        p.setCodigoRetiro("RET-ABCD1234");
        return p;
    }

    private static void esperar404(Runnable accion) {
        assertThatThrownBy(accion::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
    }

    @Test
    void noSePuedeCambiarElEstadoDeUnPedidoDeOtraSucursal() {
        when(repo.findByIdForUpdate(5L)).thenReturn(Optional.of(pedidoDeSucursal(1, "PAGADO")));

        esperar404(() -> servicio.cambiarEstado(5L, "EN_PREPARACION", 2L));
        verify(repo, never()).save(any());
    }

    @Test
    void siSePuedeEnSuPropiaSucursalYSinRestriccion() {
        when(repo.findByIdForUpdate(5L)).thenReturn(Optional.of(pedidoDeSucursal(2, "PAGADO")));
        when(repo.save(any())).thenAnswer(i -> i.getArgument(0));

        assertThat(servicio.cambiarEstado(5L, "EN_PREPARACION", 2L).getEstado()).isEqualTo("EN_PREPARACION");

        when(repo.findByIdForUpdate(6L)).thenReturn(Optional.of(pedidoDeSucursal(1, "PAGADO")));
        assertThat(servicio.cambiarEstado(6L, "EN_PREPARACION", null).getEstado()).isEqualTo("EN_PREPARACION");
    }

    @Test
    void noSePuedeEntregarConElCodigoDeOtraSucursal() {
        when(repo.findByCodigoRetiroForUpdate("RET-ABCD1234")).thenReturn(Optional.of(pedidoDeSucursal(1, "LISTO")));

        esperar404(() -> servicio.entregar("ret-abcd1234", "luis@cafe.com", 2L));
        verify(repo, never()).save(any());
    }

    @Test
    void elTableroNuncaPideMasDelTopeDeFilas() {
        servicio.tablero(null, null);
        servicio.tablero("PAGADO", 2L);

        org.mockito.ArgumentCaptor<Pageable> captor = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        verify(vista).findAllByOrderByFechaPedidoDesc(captor.capture());
        assertThat(captor.getValue().getPageSize()).isEqualTo(PedidoInternoService.MAX_FILAS_TABLERO);
        verify(vista).findBySucursalIdAndEstadoOrderByFechaPedidoAsc(eq(2L), eq("PAGADO"), any(Pageable.class));
    }
}
