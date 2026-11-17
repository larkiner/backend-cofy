package com.cafeteria.api.interno.pedido;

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

class PasarelaPagoSimuladaTests {

    private final PagoInternoRepository repo = mock(PagoInternoRepository.class);
    private final PasarelaPagoSimulada pasarela = new PasarelaPagoSimulada(repo);

    private PagoInterno pagoEn(String estado) {
        PagoInterno pago = new PagoInterno();
        pago.setEstado(estado);
        when(repo.findByPedidoIdForUpdate(5L)).thenReturn(Optional.of(pago));
        return pago;
    }

    @Test
    void apruebaElPagoPendienteYLeAsignaUnaReferenciaSimulada() {
        PagoInterno pago = pagoEn("PENDIENTE");

        pasarela.aprobarPago(5L);

        assertThat(pago.getEstado()).isEqualTo("APROBADO");
        assertThat(pago.getReferenciaTransaccion()).startsWith("SIM-");
        verify(repo).save(pago);
    }

    @Test
    void unPagoYaProcesadoDa409SinGuardar() {
        PagoInterno pago = pagoEn("APROBADO");

        assertThatThrownBy(() -> pasarela.aprobarPago(5L))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    assertThat(e.getReason()).isEqualTo("El pago ya fue procesado (estado: APROBADO)");
                });
        verify(repo, never()).save(any());
        assertThat(pago.getReferenciaTransaccion()).isNull();
    }

    @Test
    void unPedidoSinPagoDa409() {
        when(repo.findByPedidoIdForUpdate(5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> pasarela.aprobarPago(5L))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
    }
}
