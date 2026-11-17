package com.cafeteria.api.pedido;

/**
 * Cobro en línea ya creado en una pasarela, sin nada propio de un proveedor.
 *
 * @param secretoCliente dato que el navegador necesita para completar el pago
 *                       (en Stripe, el {@code client_secret} del PaymentIntent)
 * @param referencia     identificador del cobro en la pasarela; se guarda en
 *                       {@code PAGOS.REFERENCIA_TRANSACCION} y es lo que luego
 *                       permite relacionar el aviso (webhook) con el pago
 */
public record CobroOnline(String secretoCliente, String referencia) {
}
