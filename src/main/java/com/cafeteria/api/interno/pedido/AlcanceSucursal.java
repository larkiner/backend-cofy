package com.cafeteria.api.interno.pedido;

import com.cafeteria.api.interno.trabajador.ResolutorTrabajador;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * A qué sucursal está limitado el personal en el tablero de pedidos (hallazgo RUT-01).
 * BARISTA y CAJERO solo ven y operan los pedidos de la sucursal donde trabajan;
 * SUPERVISOR y ADMIN ven todas. Se puede apagar con
 * {@code app.interno.restringir-pedidos-por-sucursal=false} si el personal rota entre sedes.
 */
@Component
public class AlcanceSucursal {

    private final ResolutorTrabajador resolutorTrabajador;
    private final boolean restringir;

    public AlcanceSucursal(ResolutorTrabajador resolutorTrabajador,
                           @Value("${app.interno.restringir-pedidos-por-sucursal:true}") boolean restringir) {
        this.resolutorTrabajador = resolutorTrabajador;
        this.restringir = restringir;
    }

    /** Id de la única sucursal permitida, o {@code null} si el usuario puede ver todas. */
    public Long sucursalPermitida(Authentication auth) {
        if (!restringir || auth == null) {
            return null;
        }
        boolean veTodas = auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_SUPERVISOR".equals(a.getAuthority())
                        || "ROLE_ADMIN".equals(a.getAuthority()));
        return veTodas ? null : resolutorTrabajador.sucursalIdDe(auth.getName());
    }
}
