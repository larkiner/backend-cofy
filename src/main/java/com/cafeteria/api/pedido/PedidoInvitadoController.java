package com.cafeteria.api.pedido;

import com.cafeteria.api.pedido.dto.CrearPedidoInvitadoRequest;
import com.cafeteria.api.pedido.dto.PagoRequest;
import com.cafeteria.api.pedido.dto.PedidoInvitadoCreadoResponse;
import com.cafeteria.api.pedido.dto.StripePaymentIntentResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Compra sin registro (público, sin JWT). Mismo flujo que
 * {@link PedidoController}: crear -> pagar -> confirmar, pero la propiedad
 * del pedido se prueba con el token que devuelve la creación, enviado en
 * el header {@value #HEADER_TOKEN}. Estos pedidos no suman puntos: para
 * ganarlos hay que comprar con sesión iniciada por /api/pedidos.
 */
@RestController
@RequestMapping("/api/pedidos-invitado")
@RequiredArgsConstructor
public class PedidoInvitadoController {

    public static final String HEADER_TOKEN = "X-Pedido-Token";

    private final PedidoService pedidoService;
    private final PagoPedidoService pagoPedidoService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PedidoInvitadoCreadoResponse crear(@Valid @RequestBody CrearPedidoInvitadoRequest request) {
        return pedidoService.crearInvitado(request);
    }

    @GetMapping("/{id}")
    public PedidoClienteVista pedido(@PathVariable @Positive(message = "El identificador no es válido") Long id,
                                     @RequestHeader(HEADER_TOKEN) String token) {
        return pedidoService.pedidoInvitado(id, token);
    }

    @PostMapping("/{id}/pago")
    @ResponseStatus(HttpStatus.CREATED)
    public void pagar(@PathVariable @Positive(message = "El identificador no es válido") Long id,
                      @RequestHeader(HEADER_TOKEN) String token,
                      @Valid @RequestBody PagoRequest request) {
        pagoPedidoService.pagarInvitado(id, token, request.metodo());
    }

    @PostMapping("/{id}/pago/stripe")
    public StripePaymentIntentResponse iniciarPagoStripe(@PathVariable @Positive(message = "El identificador no es válido") Long id,
                                                         @RequestHeader(HEADER_TOKEN) String token) {
        CobroOnline cobro = pagoPedidoService.iniciarPagoEnLineaInvitado(id, token);
        return new StripePaymentIntentResponse(cobro.secretoCliente(), cobro.referencia());
    }

    /** Confirmación simulada (solo si app.pagos.simulacion-habilitada=true). */
    @PostMapping("/{id}/pago/confirmar")
    public PedidoClienteVista confirmarPago(@PathVariable @Positive(message = "El identificador no es válido") Long id,
                                            @RequestHeader(HEADER_TOKEN) String token) {
        return pagoPedidoService.confirmarPagoInvitado(id, token);
    }
}
