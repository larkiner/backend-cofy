package com.cafeteria.api.interno.pedido;

/** Proyección de una línea de pedido con el nombre del producto (consulta por lote del tablero). */
public record LineaTablero(Long pedidoId, String producto, Integer cantidad) {
}
