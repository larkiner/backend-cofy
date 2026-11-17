package com.cafeteria.api.interno.pedido;

import com.cafeteria.api.interno.pedido.dto.CambioEstadoRequest;
import com.cafeteria.api.interno.pedido.dto.EntregaRequest;
import com.cafeteria.api.interno.pedido.dto.PedidoTableroResponse;
import com.cafeteria.api.pedido.EstadoPedido;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Tablero de pedidos del personal (cualquier rol interno).
 * Flujo en barra: PAGADO -> EN_PREPARACION -> LISTO -> ENTREGADO.
 */
@RestController
@RequestMapping("/api/interno/pedidos")
@RequiredArgsConstructor
public class PedidoInternoController {

    private final PedidoInternoService pedidoInternoService;
    private final AlcanceSucursal alcanceSucursal;

    @GetMapping
    public List<PedidoTableroResponse> tablero(
            Authentication auth,
            @RequestParam(required = false)
            @Pattern(regexp = EstadoPedido.PATRON,
                     message = "Estado de pedido no válido")
            String estado,
            @RequestParam(required = false)
            @Positive(message = "La sucursal no es válida")
            Long sucursalId) {
        // BARISTA/CAJERO: siempre su sucursal, aunque pidan otra (RUT-01)
        Long propia = alcanceSucursal.sucursalPermitida(auth);
        return pedidoInternoService.tablero(estado, propia != null ? propia : sucursalId);
    }

    @PutMapping("/{id}/estado")
    public PedidoInterno cambiarEstado(Authentication auth,
                                       @PathVariable @Positive(message = "El identificador no es válido") Long id,
                                       @Valid @RequestBody CambioEstadoRequest request) {
        return pedidoInternoService.cambiarEstado(id, request.estado(),
                alcanceSucursal.sucursalPermitida(auth));
    }

    @PostMapping("/entregar")
    public PedidoInterno entregar(Authentication auth,
                                  @Valid @RequestBody EntregaRequest request) {
        return pedidoInternoService.entregar(request.codigoRetiro(), auth.getName(),
                alcanceSucursal.sucursalPermitida(auth));
    }
}
