package com.cafeteria.api.pedido;

import com.cafeteria.api.pedido.dto.StripePaymentIntentResponse;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PedidoControllerTests {

    /** El JSON hacia el frontend no cambia: sigue siendo clientSecret / paymentIntentId. */
    @Test
    void elCobroNeutralSeEntregaConLosNombresQueEsperaElFrontend() {
        var pagos = mock(PagoPedidoService.class);
        var auth = mock(Authentication.class);
        when(auth.getName()).thenReturn("ana@ejemplo.com");
        when(pagos.iniciarPagoEnLinea("ana@ejemplo.com", 7L))
                .thenReturn(new CobroOnline("secreto", "pi_123"));
        var controller = new PedidoController(mock(PedidoService.class), pagos);

        StripePaymentIntentResponse respuesta = controller.iniciarPagoStripe(auth, 7L);

        assertThat(respuesta.clientSecret()).isEqualTo("secreto");
        assertThat(respuesta.paymentIntentId()).isEqualTo("pi_123");
    }
}
