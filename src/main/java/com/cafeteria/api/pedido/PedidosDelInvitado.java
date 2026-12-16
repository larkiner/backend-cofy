package com.cafeteria.api.pedido;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Comprueba con su token el acceso a un pedido de invitado. Es el par de
 * {@link PedidosDelCliente} para quien compra sin cuenta.
 */
@Component
@RequiredArgsConstructor
public class PedidosDelInvitado {

    private final PedidoInvitadoAccesoRepository pedidoInvitadoAccesoRepository;
    private final PedidoClienteVistaRepository pedidoClienteVistaRepository;

    /** Pedido de invitado ya validado, con el email para el recibo. */
    public record PedidoInvitado(PedidoClienteVista pedido, String email) {
    }

    /**
     * Devuelve el pedido solo si es de invitado y el token coincide con el
     * hash guardado. Cualquier fallo es 404, igual que con un pedido ajeno:
     * no se revela si el pedido existe.
     */
    public PedidoInvitado pedidoDelInvitado(Long pedidoId, String token) {
        PedidoInvitadoAcceso acceso = pedidoInvitadoAccesoRepository.findById(pedidoId)
                .orElseThrow(PedidosDelInvitado::pedidoNoEncontrado);
        if (!TokenInvitado.coincide(token, acceso.getTokenInvitadoHash())) {
            throw pedidoNoEncontrado();
        }
        PedidoClienteVista pedido = pedidoClienteVistaRepository.findById(pedidoId)
                .orElseThrow(PedidosDelInvitado::pedidoNoEncontrado);
        return new PedidoInvitado(pedido, acceso.getInvitadoEmail());
    }

    private static ResponseStatusException pedidoNoEncontrado() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Pedido no encontrado");
    }
}
