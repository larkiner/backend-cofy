package com.cafeteria.api.pedido;

import com.cafeteria.api.cliente.ClienteAuthRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resuelve al cliente autenticado y comprueba que un pedido le pertenezca.
 * Es el único lugar con esta regla: antes estaba copiada en
 * {@code PedidoService} y en {@code StripePaymentService}.
 */
@Component
@RequiredArgsConstructor
public class PedidosDelCliente {

    private final ClienteAuthRepository clienteAuthRepository;
    private final PedidoClienteVistaRepository pedidoClienteVistaRepository;

    /** Id del cliente a partir del email del JWT (401 si ya no existe). */
    public Long clienteIdDe(String email) {
        return clienteAuthRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Cliente no encontrado"))
                .getId();
    }

    /** Devuelve el pedido solo si pertenece al cliente autenticado. */
    public PedidoClienteVista pedidoDelCliente(String email, Long pedidoId) {
        PedidoClienteVista pedido = pedidoClienteVistaRepository.findById(pedidoId)
                .orElseThrow(PedidosDelCliente::pedidoNoEncontrado);
        // En este orden: los pedidos de invitado y de mostrador tienen CLIENTE_ID NULL.
        if (!clienteIdDe(email).equals(pedido.getClienteId())) {
            throw pedidoNoEncontrado(); // 404: no revelar pedidos ajenos
        }
        return pedido;
    }

    private static ResponseStatusException pedidoNoEncontrado() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido no encontrado");
    }
}
