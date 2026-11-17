package com.cafeteria.api.interno.pedido;

import com.cafeteria.api.interno.venta.DetallePedidoVenta;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

/**
 * Líneas de varios pedidos en una sola consulta (sin consultas por fila). El
 * {@code JOIN} a PRODUCTOS va por su clave primaria y {@code DETALLE_PEDIDO}
 * usa el índice sobre {@code pedido_id}.
 */
public interface DetalleTableroRepository extends JpaRepository<DetallePedidoVenta, Long> {

    @Query("""
            select new com.cafeteria.api.interno.pedido.LineaTablero(d.pedidoId, p.nombre, d.cantidad)
            from DetallePedidoVenta d
            join Producto p on p.id = d.productoId
            where d.pedidoId in :ids
            order by d.pedidoId, d.id
            """)
    List<LineaTablero> lineasDePedidos(@Param("ids") Collection<Long> ids);
}
