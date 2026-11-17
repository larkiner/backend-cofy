package com.cafeteria.api.interno.venta;

import com.cafeteria.api.interno.pedido.PedidoInterno;
import com.cafeteria.api.interno.pedido.PedidoInternoRepository;
import com.cafeteria.api.interno.producto.Producto;
import com.cafeteria.api.interno.producto.ProductoRepository;
import com.cafeteria.api.interno.trabajador.ResolutorTrabajador;
import com.cafeteria.api.interno.venta.dto.ItemVentaRequest;
import com.cafeteria.api.interno.venta.dto.VentaMostradorRequest;
import com.cafeteria.api.interno.venta.dto.VentaMostradorResponse;
import com.cafeteria.api.pedido.EstadoPago;
import com.cafeteria.api.pedido.LineasPedido;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Venta de mostrador: el cliente llega a la sucursal, el personal
 * arma el pedido y lo cobra al momento. Sin cliente registrado, sin
 * código de retiro que presentar después: el pedido nace ya PAGADO
 * y entra a la misma cola de preparación que los pedidos en línea.
 *
 * Requiere el Script 6 (CLIENTE_ID opcional + grants de INSERT
 * sobre PEDIDOS/DETALLE_PEDIDO/PAGOS para ROL_EMPLEADO).
 */
@Service
@RequiredArgsConstructor
public class VentaMostradorService {

    private final ProductoRepository productoRepository;
    private final ResolutorTrabajador resolutorTrabajador;
    private final PedidoVentaRepository pedidoVentaRepository;
    private final DetallePedidoVentaRepository detallePedidoVentaRepository;
    private final PagoVentaRepository pagoVentaRepository;
    private final PedidoInternoRepository pedidoInternoRepository;

    public VentaMostradorResponse crear(String emailEmpleado, VentaMostradorRequest request) {
        Long sucursalId = resolutorTrabajador.sucursalIdDe(emailEmpleado);

        // Una sola consulta para todos los ítems (en vez de una por ítem):
        // el precio se sigue releyendo siempre del inventario en la BD, solo
        // que en lote.
        List<Long> productoIds = request.items().stream()
                .map(ItemVentaRequest::productoId)
                .distinct()
                .toList();
        Map<Long, Producto> productosPorId = productoRepository.findAllById(productoIds).stream()
                .collect(Collectors.toMap(Producto::getId, Function.identity()));

        var calculo = LineasPedido.calcular(request.items(),
                ItemVentaRequest::productoId, ItemVentaRequest::cantidad,
                id -> {
                    Producto producto = productosPorId.get(id);
                    if (producto == null) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "El producto " + id + " no existe");
                    }
                    if (!"S".equals(producto.getDisponible())) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                                "El producto " + producto.getNombre() + " no está disponible");
                    }
                    return producto.getPrecio();
                });
        BigDecimal total = calculo.total();

        PedidoVenta pedido = new PedidoVenta();
        pedido.setSucursalId(sucursalId);
        pedido.setTotal(total);
        pedidoVentaRepository.save(pedido);

        for (LineasPedido.Linea linea : calculo.lineas()) {
            var detalle = new DetallePedidoVenta();
            detalle.setPedidoId(pedido.getId());
            detalle.setProductoId(linea.productoId());
            detalle.setCantidad(linea.cantidad());
            detalle.setPrecioUnitario(linea.precioUnitario());
            detallePedidoVentaRepository.save(detalle);
        }

        // Se cobró en persona: el pago nace APROBADO. Ese INSERT dispara
        // TRG_PAGOS_APROBADO igual que un UPDATE, generando el código de
        // retiro y pasando el pedido a PAGADO de inmediato.
        PagoVenta pago = new PagoVenta();
        pago.setPedidoId(pedido.getId());
        pago.setMetodoPago(request.metodoPago());
        pago.setMonto(total);
        pago.setEstado(EstadoPago.APROBADO.name());
        pago.setReferenciaTransaccion("MOSTRADOR-" + pedido.getId());
        pagoVentaRepository.save(pago);

        PedidoInterno resultado = pedidoInternoRepository.findById(pedido.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR, "No se pudo leer el pedido creado"));

        return new VentaMostradorResponse(
                resultado.getId(), resultado.getTotal(),
                resultado.getEstado(), resultado.getCodigoRetiro());
    }
}
