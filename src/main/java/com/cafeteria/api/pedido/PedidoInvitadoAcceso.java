package com.cafeteria.api.pedido;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * Vista VW_PEDIDO_INVITADO_ACCESO: hash del token y email de cada pedido
 * de invitado. Permite validar el acceso sin SELECT a la tabla base
 * PEDIDOS (ver db/compra_invitado_y_puntos.sql).
 */
@Entity
@Immutable
@Table(name = "VW_PEDIDO_INVITADO_ACCESO")
@Getter
@NoArgsConstructor
public class PedidoInvitadoAcceso {

    @Id
    @Column(name = "PEDIDO_ID")
    private Long pedidoId;

    @Column(name = "TOKEN_INVITADO_HASH")
    private String tokenInvitadoHash;

    @Column(name = "INVITADO_EMAIL")
    private String invitadoEmail;
}
