package com.cafeteria.api.cliente;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * Vista VW_CLIENTE_PUNTOS: saldo de puntos del cliente. Los suma el
 * trigger TRG_PEDIDOS_PUNTOS cuando un pedido con cliente pasa a PAGADO
 * (ver db/compra_invitado_y_puntos.sql).
 */
@Entity
@Immutable
@Table(name = "VW_CLIENTE_PUNTOS")
@Getter
@NoArgsConstructor
public class ClientePuntos {

    @Id
    private Long id;

    private String email;

    private Integer puntos;
}
