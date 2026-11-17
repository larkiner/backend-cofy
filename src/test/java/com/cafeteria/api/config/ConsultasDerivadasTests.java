package com.cafeteria.api.config;

import com.cafeteria.api.cliente.ClienteAuth;
import com.cafeteria.api.interno.metrica.MetricaSucursal;
import com.cafeteria.api.interno.pedido.PedidoEmpleadoVista;
import com.cafeteria.api.interno.trabajador.TrabajadorAuth;
import com.cafeteria.api.interno.turno.Turno;
import com.cafeteria.api.pedido.PedidoClienteVista;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.query.parser.PartTree;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Los repositorios nuevos o cambiados de la auditoría usan consultas derivadas del nombre
 * del método: Spring las valida al arrancar la API (que necesita Oracle). Aquí se comprueba
 * sin Oracle que cada nombre se entiende y que sus propiedades existen en la entidad, para
 * que un error no se descubra recién al desplegar.
 */
class ConsultasDerivadasTests {

    private static PartTree entender(String metodo, Class<?> entidad) {
        return new PartTree(metodo, entidad); // lanza si la propiedad no existe o el nombre no se entiende
    }

    @Test
    void laBusquedaDeAliasConEtiquetaSeEntiendeEnClientesYTrabajadores() {
        String metodo = "existsByEmailStartingWithIgnoreCaseAndEmailEndingWithIgnoreCase";

        assertThat(entender(metodo, ClienteAuth.class).isExistsProjection()).isTrue();
        assertThat(entender(metodo, TrabajadorAuth.class).getParts()).hasSize(2);
    }

    @Test
    void lasConsultasConTopeDeFilasSeEntienden() {
        entender("findByClienteIdOrderByFechaPedidoDesc", PedidoClienteVista.class);
        entender("findByClienteIdAndEstadoNotOrderByFechaPedidoDesc", PedidoClienteVista.class);
        assertThat(entender("countByClienteIdAndEstado", PedidoClienteVista.class).isCountProjection()).isTrue();
        entender("findAllByOrderByFechaPedidoDesc", PedidoEmpleadoVista.class);
        entender("findByEstadoOrderByFechaPedidoAsc", PedidoEmpleadoVista.class);
        entender("findBySucursalIdOrderByFechaPedidoDesc", PedidoEmpleadoVista.class);
        entender("findBySucursalIdAndEstadoOrderByFechaPedidoAsc", PedidoEmpleadoVista.class);
        entender("findByTrabajadorIdOrderByFechaDesc", Turno.class);
        entender("findAllByOrderByFechaDescSucursalIdAsc", MetricaSucursal.class);
        entender("findBySucursalIdOrderByFechaDesc", MetricaSucursal.class);
    }
}
