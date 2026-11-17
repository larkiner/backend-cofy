package com.cafeteria.api.interno.pedido.dto;

/** Una línea de un pedido en el tablero: qué producto y cuántas unidades. */
public record ItemTablero(String producto, Integer cantidad) {
}
