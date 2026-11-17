package com.cafeteria.api.interno.pedido;

import com.stripe.Stripe;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Eventos de Stripe con firma real (HMAC-SHA256 del secreto del webhook). Sin red ni Oracle. */
class StripeWebhookServiceTests {

    private static final String SECRETO = "whsec_prueba";

    private final PagoInternoRepository repo = mock(PagoInternoRepository.class);
    private final StripeWebhookService servicio = new StripeWebhookService(repo);

    StripeWebhookServiceTests() {
        ReflectionTestUtils.setField(servicio, "webhookSecret", SECRETO);
    }

    private static String evento(String tipo, String intentId) {
        return """
                {"id":"evt_1","object":"event","api_version":"%s","created":%d,"livemode":false,
                 "type":"%s","data":{"object":{"id":"%s","object":"payment_intent",
                 "amount":1000,"currency":"cop"}}}
                """.formatted(Stripe.API_VERSION, Instant.now().getEpochSecond(), tipo, intentId);
    }

    private static String firmar(String payload, String secreto) throws Exception {
        long t = Instant.now().getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secreto.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String v1 = HexFormat.of().formatHex(
                mac.doFinal((t + "." + payload).getBytes(StandardCharsets.UTF_8)));
        return "t=" + t + ",v1=" + v1;
    }

    private PagoInterno pagoEn(String estado) {
        PagoInterno pago = new PagoInterno();
        pago.setEstado(estado);
        when(repo.findByReferenciaTransaccionForUpdate("pi_1")).thenReturn(Optional.of(pago));
        return pago;
    }

    private void procesar(String tipo) throws Exception {
        String payload = evento(tipo, "pi_1");
        servicio.procesar(payload, firmar(payload, SECRETO));
    }

    @Test
    void elCobroExitosoApruebaElPagoPendiente() throws Exception {
        PagoInterno pago = pagoEn("PENDIENTE");

        procesar("payment_intent.succeeded");

        assertThat(pago.getEstado()).isEqualTo("APROBADO");
    }

    @Test
    void elCobroFallidoRechazaElPagoPendiente() throws Exception {
        PagoInterno pago = pagoEn("PENDIENTE");

        procesar("payment_intent.payment_failed");

        assertThat(pago.getEstado()).isEqualTo("RECHAZADO");
    }

    @Test
    void unAvisoRepetidoNoCambiaUnPagoYaProcesado() throws Exception {
        PagoInterno aprobado = pagoEn("APROBADO");
        procesar("payment_intent.payment_failed");
        assertThat(aprobado.getEstado()).isEqualTo("APROBADO");

        PagoInterno rechazado = pagoEn("RECHAZADO");
        procesar("payment_intent.succeeded");
        assertThat(rechazado.getEstado()).isEqualTo("RECHAZADO");
    }

    @Test
    void unEventoDeOtroTipoSeIgnora() throws Exception {
        procesar("charge.refunded");

        verifyNoInteractions(repo);
    }

    @Test
    void conLaFirmaDeOtroSecretoDa400() throws Exception {
        String payload = evento("payment_intent.succeeded", "pi_1");

        assertThatThrownBy(() -> servicio.procesar(payload, firmar(payload, "otro_secreto")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        verifyNoInteractions(repo);
    }

    @Test
    void sinFirmaDa400() {
        assertThatThrownBy(() -> servicio.procesar(evento("payment_intent.succeeded", "pi_1"), null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void unPagoDesconocidoDa404() throws Exception {
        when(repo.findByReferenciaTransaccionForUpdate("pi_1")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> procesar("payment_intent.succeeded"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(404));
    }
}
