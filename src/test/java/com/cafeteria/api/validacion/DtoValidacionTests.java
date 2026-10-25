package com.cafeteria.api.validacion;

import com.cafeteria.api.auth.dto.LoginRequest;
import com.cafeteria.api.interno.pedido.dto.EntregaRequest;
import com.cafeteria.api.interno.producto.dto.ProductoRequest;
import com.cafeteria.api.interno.trabajador.dto.CrearTrabajadorRequest;
import com.cafeteria.api.interno.venta.dto.ItemVentaRequest;
import com.cafeteria.api.interno.venta.dto.VentaMostradorRequest;
import com.cafeteria.api.pedido.dto.CrearPedidoRequest;
import com.cafeteria.api.pedido.dto.ItemPedidoRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Restricciones de los DTO de entrada (Bean Validation), sin contexto de Spring. */
class DtoValidacionTests {

    private final Validator validador = Validation.buildDefaultValidatorFactory().getValidator();

    private static Set<String> campos(Set<? extends ConstraintViolation<?>> violaciones) {
        return violaciones.stream().map(v -> v.getPropertyPath().toString()).collect(Collectors.toSet());
    }

    private static ProductoRequest producto(String precio, Long categoria, String imagen) {
        return new ProductoRequest("Latte", "Con leche", new BigDecimal(precio), categoria, "S", imagen);
    }

    // ---------------------------- pedidos ----------------------------

    @Test
    void pedidoConMasDe50ItemsSeRechaza() {
        List<ItemPedidoRequest> items = IntStream.rangeClosed(1, 51)
                .mapToObj(i -> new ItemPedidoRequest((long) i, 1)).toList();

        var violaciones = validador.validate(new CrearPedidoRequest(1L, items));

        assertThat(campos(violaciones)).containsExactly("items");
        assertThat(violaciones.iterator().next().getMessage()).contains("50");
    }

    @Test
    void pedidoConExactamente50ItemsEsValido() {
        List<ItemPedidoRequest> items = IntStream.rangeClosed(1, 50)
                .mapToObj(i -> new ItemPedidoRequest((long) i, 99)).toList();

        assertThat(validador.validate(new CrearPedidoRequest(1L, items))).isEmpty();
    }

    @Test
    void cantidadDe100OIdsNoPositivosSeRechazan() {
        assertThat(campos(validador.validate(new ItemPedidoRequest(1L, 100)))).containsExactly("cantidad");
        assertThat(campos(validador.validate(new ItemPedidoRequest(0L, 1)))).containsExactly("productoId");
        assertThat(campos(validador.validate(new ItemPedidoRequest(1L, 0)))).containsExactly("cantidad");
        assertThat(validador.validate(new ItemPedidoRequest(1L, 99))).isEmpty();
        assertThat(campos(validador.validate(new CrearPedidoRequest(-1L,
                List.of(new ItemPedidoRequest(1L, 1)))))).containsExactly("sucursalId");
    }

    @Test
    void ventaDeMostradorTieneLosMismosTopes() {
        List<ItemVentaRequest> items = IntStream.rangeClosed(1, 51)
                .mapToObj(i -> new ItemVentaRequest((long) i, 1)).toList();

        assertThat(campos(validador.validate(new VentaMostradorRequest(items, "EFECTIVO"))))
                .containsExactly("items");
        assertThat(campos(validador.validate(new ItemVentaRequest(1L, 100)))).containsExactly("cantidad");
        assertThat(campos(validador.validate(new ItemVentaRequest(-5L, 1)))).containsExactly("productoId");
    }

    // ---------------------------- productos ----------------------------

    @Test
    void imagenUrlConEsquemaPeligrosoSeRechaza() {
        for (String peligrosa : List.of("javascript:alert(1)", "JaVaScRiPt:alert(1)",
                "data:text/html;base64,PHNjcmlwdD4=", "http://sitio.com/foto.jpg",
                "//evil.com/x.jpg", "ftp://x/y.jpg", "https://a.com/x y.jpg",
                "https://a.com/<script>")) {
            assertThat(campos(validador.validate(producto("5000", 1L, peligrosa))))
                    .as(peligrosa).containsExactly("imagenUrl");
        }
    }

    @Test
    void imagenUrlValidaSeAcepta() {
        for (String valida : new String[]{null, "",
                "https://jjbmnbhfnllzzeycbomn.supabase.co/storage/v1/object/public/imagenes/productos/52a7ade8-220d-4c40-a742-fef60eb8895b.webp",
                "/img/menu/espresso.jpg", "/img/menu/chocolate-caliente.jpg", "img/menu/latte.jpg"}) {
            assertThat(validador.validate(producto("5000", 1L, valida))).as(String.valueOf(valida)).isEmpty();
        }
    }

    @Test
    void precioYCategoriaTienenTopes() {
        assertThat(campos(validador.validate(producto("10000000.01", 1L, null)))).contains("precio");
        assertThat(campos(validador.validate(producto("99999999", 1L, null)))).contains("precio");
        assertThat(campos(validador.validate(producto("10.123", 1L, null)))).containsExactly("precio");
        assertThat(campos(validador.validate(producto("0", 1L, null)))).containsExactly("precio");
        assertThat(campos(validador.validate(producto("5000", 0L, null)))).containsExactly("categoriaId");
        assertThat(validador.validate(producto("10000000", 1L, null))).isEmpty();
        assertThat(validador.validate(producto("4500.50", 3L, null))).isEmpty();
    }

    // ---------------------------- entrega, trabajador, login ----------------------------

    @Test
    void codigoDeRetiroDebeTenerElFormatoDelTrigger() {
        assertThat(validador.validate(new EntregaRequest("RET-K7X2M9QF"))).isEmpty();
        assertThat(validador.validate(new EntregaRequest(" ret-k7x2m9qf "))).isEmpty(); // el servicio hace trim+upper
        assertThat(validador.validate(new EntregaRequest("RET-7KQ2M9XA"))).isEmpty();

        for (String mal : List.of("K7X2M9QF", "RET-K7X2M9Q", "RET-K7X2M9QFZ", "RET-K7X2-9QF",
                "' OR 1=1 --", "RET-" + "A".repeat(40))) {
            assertThat(validador.validate(new EntregaRequest(mal))).as(mal).isNotEmpty();
        }
    }

    @Test
    void telefonoDelTrabajadorEsOpcionalPeroSiVieneTiene10Digitos() {
        assertThat(validador.validate(trabajador(null, 1L))).isEmpty();
        assertThat(validador.validate(trabajador("3001234567", 1L))).isEmpty();
        assertThat(campos(validador.validate(trabajador("300-123", 1L)))).containsExactly("telefono");
        assertThat(campos(validador.validate(trabajador("3001234567", 0L)))).containsExactly("sucursalId");
    }

    private static CrearTrabajadorRequest trabajador(String telefono, Long sucursalId) {
        return new CrearTrabajadorRequest("Luis", "luis@ejemplo.com", telefono,
                "Clave-Segura-9", "BARISTA", sucursalId);
    }

    @Test
    void loginAcotaLaLongitudDeEmailYPassword() {
        // @Email limita la parte local a 64; se alarga el dominio (etiquetas de 60) hasta el tope.
        String base = "a@" + ("b".repeat(60) + ".").repeat(2);
        String email150 = base + "c".repeat(150 - base.length() - 4) + ".com";
        String email151 = base + "c".repeat(151 - base.length() - 4) + ".com";
        assertThat(email150).hasSize(150);
        assertThat(validador.validate(new LoginRequest(email150, "x"))).isEmpty();
        List<String> campos = new ArrayList<>(campos(validador.validate(
                new LoginRequest(email151, "p".repeat(73)))));

        assertThat(campos).containsExactlyInAnyOrder("email", "password");
    }
}
