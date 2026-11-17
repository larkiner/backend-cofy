package com.cafeteria.api.pedido;

import com.stripe.StripeClient;
import com.stripe.exception.StripeException;
import com.stripe.model.PaymentIntent;
import com.stripe.net.RequestOptions;
import com.stripe.param.PaymentIntentCreateParams;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/**
 * Implementación de {@link PasarelaCobroOnline} con Stripe: crea un
 * PaymentIntent por pedido; la aprobación final llega por webhook.
 *
 * Solo habla con Stripe. Las reglas del negocio y la fila de PAGOS viven en
 * {@link PagoPedidoService}. Sin acceso a BD ni transacciones: la llamada HTTP a
 * Stripe no debe retener una conexión del pool.
 */
@Service
public class StripePaymentService implements PasarelaCobroOnline {

    private static final String PREFIJO_INTENT = "pi_";

    @Value("${app.stripe.secret-key:}")
    private String stripeSecretKey;

    @Value("${app.stripe.currency:cop}")
    private String currency;

    /** Cliente de Stripe reutilizado entre llamadas (se crea al primer uso). */
    private volatile StripeClient clienteStripe;

    @Override
    public void verificarDisponible() {
        if (stripeSecretKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Los pagos con tarjeta no están configurados en este entorno");
        }
    }

    @Override
    public CobroOnline crearCobro(Long pedidoId, BigDecimal total, String emailCliente) {
        verificarDisponible();
        try {
            var params = PaymentIntentCreateParams.builder()
                    .setAmount(montoEnUnidadMenor(total))
                    .setCurrency(currency.toLowerCase())
                    .setReceiptEmail(emailCliente)
                    .addPaymentMethodType("card")
                    .putMetadata("pedido_id", pedidoId.toString())
                    .build();
            // La clave de idempotencia hace que dos clics simultáneos obtengan el
            // mismo PaymentIntent en Stripe.
            var opciones = RequestOptions.builder()
                    .setIdempotencyKey("pedido-" + pedidoId + "-stripe")
                    .build();
            return aCobro(clienteStripe().paymentIntents().create(params, opciones));
        } catch (StripeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "No fue posible iniciar el pago con Stripe", ex);
        }
    }

    @Override
    public Optional<CobroOnline> recuperarCobro(String referencia) {
        // Una referencia que no es de un PaymentIntent (p. ej. "SIM-..." de la
        // pasarela simulada) no es de Stripe y no se puede reutilizar.
        if (referencia == null || !referencia.startsWith(PREFIJO_INTENT)) {
            return Optional.empty();
        }
        verificarDisponible();
        try {
            return Optional.of(aCobro(clienteStripe().paymentIntents().retrieve(referencia)));
        } catch (StripeException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "No fue posible recuperar el pago de Stripe", ex);
        }
    }

    private static long montoEnUnidadMenor(BigDecimal total) {
        try {
            // COP es una moneda de dos decimales para la API de Stripe.
            return total.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
        } catch (ArithmeticException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "El total del pedido no tiene un monto válido para Stripe", ex);
        }
    }

    private StripeClient clienteStripe() {
        StripeClient actual = clienteStripe;
        if (actual == null) {
            synchronized (this) {
                if (clienteStripe == null) {
                    clienteStripe = new StripeClient(stripeSecretKey);
                }
                actual = clienteStripe;
            }
        }
        return actual;
    }

    private static CobroOnline aCobro(PaymentIntent intent) {
        return new CobroOnline(intent.getClientSecret(), intent.getId());
    }
}
