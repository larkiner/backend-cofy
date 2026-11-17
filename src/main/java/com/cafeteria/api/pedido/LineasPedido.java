package com.cafeteria.api.pedido;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Cálculo común de las líneas y el total de un pedido, compartido por el
 * pedido en línea ({@code PedidoService}) y la venta de mostrador
 * ({@code VentaMostradorService}).
 *
 * El precio de cada línea SIEMPRE lo aporta quien llama a partir de la BD
 * (función {@code precioDe}); nunca se toma del cuerpo de la petición.
 * Quien llama decide además qué es "producto inválido" (inexistente, no
 * disponible…) lanzando su propio error desde {@code precioDe}.
 */
public final class LineasPedido {

    private LineasPedido() {
    }

    /** Una línea ya valorada con el precio de la BD. */
    public record Linea(Long productoId, Integer cantidad, BigDecimal precioUnitario) {
    }

    public record Resultado(List<Linea> lineas, BigDecimal total) {
    }

    public static <I> Resultado calcular(List<I> items,
                                         Function<I, Long> productoId,
                                         Function<I, Integer> cantidad,
                                         Function<Long, BigDecimal> precioDe) {
        BigDecimal total = BigDecimal.ZERO;
        var lineas = new ArrayList<Linea>();
        for (I item : items) {
            Long id = productoId.apply(item);
            Integer unidades = cantidad.apply(item);
            BigDecimal precio = precioDe.apply(id);

            lineas.add(new Linea(id, unidades, precio));
            total = total.add(precio.multiply(BigDecimal.valueOf(unidades)));
        }
        return new Resultado(lineas, total);
    }
}
