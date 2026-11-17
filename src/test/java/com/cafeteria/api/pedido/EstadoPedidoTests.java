package com.cafeteria.api.pedido;

import com.cafeteria.api.interno.pedido.PedidoInternoRepository;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;

import static com.cafeteria.api.pedido.EstadoPedido.CANCELADO;
import static com.cafeteria.api.pedido.EstadoPedido.EN_PREPARACION;
import static com.cafeteria.api.pedido.EstadoPedido.ENTREGADO;
import static com.cafeteria.api.pedido.EstadoPedido.LISTO;
import static com.cafeteria.api.pedido.EstadoPedido.PAGADO;
import static com.cafeteria.api.pedido.EstadoPedido.PENDIENTE_PAGO;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Reglas de estados de pedido y guardas contra deriva: las anotaciones y el
 * JPQL solo admiten cadenas fijas, así que estas pruebas fallan si dejan de
 * coincidir con el enum.
 */
class EstadoPedidoTests {

    @Test
    void elPatronDeValidacionCoincideConLosValoresDelEnum() {
        String esperado = Arrays.stream(EstadoPedido.values())
                .map(Enum::name).collect(Collectors.joining("|"));

        assertThat(EstadoPedido.PATRON).isEqualTo(esperado);
    }

    @Test
    void elPatronDelTableroCoincideConLosDestinosDeLasTransiciones() {
        String destinos = Arrays.stream(EstadoPedido.values())
                .map(EstadoPedido::siguienteEnTablero)
                .flatMap(Optional::stream)
                .map(Enum::name).collect(Collectors.joining("|"));

        assertThat(EstadoPedido.PATRON_DESTINOS_DEL_TABLERO).isEqualTo(destinos);
    }

    @Test
    void elTableroSoloAvanzaDePagadoAPreparacionYDePreparacionAListo() {
        assertThat(PAGADO.siguienteEnTablero()).contains(EN_PREPARACION);
        assertThat(EN_PREPARACION.siguienteEnTablero()).contains(LISTO);
        assertThat(PENDIENTE_PAGO.siguienteEnTablero()).isEmpty();
        assertThat(LISTO.siguienteEnTablero()).isEmpty();
        assertThat(ENTREGADO.siguienteEnTablero()).isEmpty();
        assertThat(CANCELADO.siguienteEnTablero()).isEmpty();
    }

    @Test
    void soloSeEntregaLoPagadoEnPreparacionOListo() {
        assertThat(PAGADO.sePuedeEntregar()).isTrue();
        assertThat(EN_PREPARACION.sePuedeEntregar()).isTrue();
        assertThat(LISTO.sePuedeEntregar()).isTrue();
        assertThat(PENDIENTE_PAGO.sePuedeEntregar()).isFalse();
        assertThat(ENTREGADO.sePuedeEntregar()).isFalse();
        assertThat(CANCELADO.sePuedeEntregar()).isFalse();
    }

    @Test
    void deReconoceSoloElNombreExactoYTolerarNulos() {
        assertThat(EstadoPedido.de("PAGADO")).contains(PAGADO);
        assertThat(EstadoPedido.de("pagado")).isEmpty();
        assertThat(EstadoPedido.de("OTRO")).isEmpty();
        assertThat(EstadoPedido.de(null)).isEmpty();
    }

    @Test
    void esComparaElTextoDeLaBdConElEstado() {
        assertThat(PENDIENTE_PAGO.es("PENDIENTE_PAGO")).isTrue();
        assertThat(PENDIENTE_PAGO.es("PAGADO")).isFalse();
        assertThat(PENDIENTE_PAGO.es(null)).isFalse();
    }

    @Test
    void laCancelacionAutomaticaUsaLosNombresDelEnum() throws NoSuchMethodException {
        String jpql = PedidoInternoRepository.class
                .getMethod("cancelarPendientesSinPago", LocalDateTime.class)
                .getAnnotation(Query.class).value();

        assertThat(jpql)
                .contains("'" + CANCELADO.name() + "'")
                .contains("'" + PENDIENTE_PAGO.name() + "'");
    }
}
