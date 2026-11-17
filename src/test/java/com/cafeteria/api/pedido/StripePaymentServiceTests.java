package com.cafeteria.api.pedido;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Lo que el adaptador de Stripe decide por sí mismo, sin llamar a Stripe. */
class StripePaymentServiceTests {

    private final StripePaymentService stripe = new StripePaymentService();

    private void configurar(String clave) {
        ReflectionTestUtils.setField(stripe, "stripeSecretKey", clave);
        ReflectionTestUtils.setField(stripe, "currency", "cop");
    }

    private static void esperarEstado(Runnable accion, int estado) {
        assertThatThrownBy(accion::run).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(estado));
    }

    @Test
    void sinClaveNoEstaDisponibleYResponde503() {
        configurar("");

        esperarEstado(stripe::verificarDisponible, 503);
    }

    @Test
    void conClaveEstaDisponible() {
        configurar("sk_test_algo");

        assertThatCode(stripe::verificarDisponible).doesNotThrowAnyException();
    }

    @Test
    void unaReferenciaQueNoEsDeStripeNoSePuedeRecuperar() {
        configurar("");

        assertThat(stripe.recuperarCobro(null)).isEmpty();
        assertThat(stripe.recuperarCobro("SIM-123")).isEmpty();
        assertThat(stripe.recuperarCobro("MOSTRADOR-9")).isEmpty();
    }

    @Test
    void unTotalQueNoSePuedeExpresarEnUnidadMenorDa400SinLlamarAStripe() {
        configurar("sk_test_algo");

        // 10.005 en unidad menor serían 1000.5: Stripe solo admite enteros.
        esperarEstado(() -> stripe.crearCobro(7L, new BigDecimal("10.005"), "ana@ejemplo.com"), 400);
    }
}
