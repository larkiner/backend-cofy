package com.cafeteria.api.error;

import com.cafeteria.api.interno.pedido.PedidoInternoController;
import com.cafeteria.api.interno.pedido.PedidoInternoService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * El manejador global no debe filtrar mensajes internos (Jackson, Oracle, excepciones
 * arbitrarias) y debe mantener la forma de ErrorResponse. Sin Oracle ni contexto Spring.
 */
class ApiExceptionHandlerTests {

    record Cuerpo(@NotBlank String nombre, @Max(99) Integer cantidad) {
    }

    /** Controller de prueba que provoca cada tipo de error. */
    @RestController
    static class ControllerDePrueba {

        @PostMapping("/t/json")
        String json(@Valid @RequestBody Cuerpo cuerpo) {
            return "ok";
        }

        @GetMapping("/t/id/{id}")
        String porId(@PathVariable Long id) {
            return "ok";
        }

        @GetMapping("/t/obligatorio")
        String obligatorio(@RequestParam int n) {
            return "ok";
        }

        @GetMapping("/t/positivo")
        String positivo(@RequestParam @Positive(message = "Debe ser positivo") Long sucursalId) {
            return "ok";
        }

        @PostMapping("/t/mixto/{id}")
        String mixto(@PathVariable @Positive(message = "Id no válido") Long id,
                     @Valid @RequestBody Cuerpo cuerpo) {
            return "ok";
        }

        @GetMapping("/t/boom")
        String boom() {
            throw new IllegalStateException("conexion jdbc:oracle:thin:@//10.0.0.9/XEPDB1 usuario CAFETERIA_APP");
        }

        @GetMapping("/t/integridad")
        String integridad() {
            throw new DataIntegrityViolationException(
                    "ORA-00001: unique constraint (CAFETERIA_APP.UQ_CLIENTES_EMAIL) violated");
        }

        @GetMapping("/t/denegado")
        String denegado() {
            throw new AccessDeniedException("detalle interno");
        }

        @GetMapping("/t/noauth")
        String noAuth() {
            throw new BadCredentialsException("detalle interno");
        }

        @GetMapping("/t/stripe")
        String stripe() {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "No fue posible iniciar el pago con Stripe",
                    new RuntimeException("Invalid API Key provided: sk_test_SECRETO"));
        }

        @GetMapping("/t/solo-get")
        String soloGet() {
            return "ok";
        }
    }

    private final LocalValidatorFactoryBean validador = crearValidador();

    private static LocalValidatorFactoryBean crearValidador() {
        LocalValidatorFactoryBean v = new LocalValidatorFactoryBean();
        v.afterPropertiesSet();
        return v;
    }

    private MockMvc mvc(Object... controllers) {
        return MockMvcBuilders.standaloneSetup(controllers)
                .setControllerAdvice(new ApiExceptionHandler())
                .setValidator(validador)
                .build();
    }

    private final MockMvc mvc = mvc(new ControllerDePrueba());

    @Test
    void jsonMalFormadoNoFiltraElMensajeDeJackson() throws Exception {
        mvc.perform(post("/t/json").contentType(MediaType.APPLICATION_JSON).content("{\"nombre\": \"x\", "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("El cuerpo de la petición no es válido"))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.path").value("/t/json"))
                .andExpect(content().string(not(containsString("com.cafeteria"))))
                .andExpect(content().string(not(containsString("jackson"))))
                .andExpect(content().string(not(containsString("Unexpected"))))
                .andExpect(content().string(not(containsString("line:"))));
    }

    @Test
    void tipoIncorrectoEnElCuerpoTampocoFiltraNombresDeClases() throws Exception {
        mvc.perform(post("/t/json").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\": \"x\", \"cantidad\": \"abc\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("El cuerpo de la petición no es válido"))
                .andExpect(content().string(not(containsString("java.lang"))))
                .andExpect(content().string(not(containsString("Cuerpo"))));
    }

    @Test
    void validacionDelCuerpoConservaElDetallePorCampo() throws Exception {
        mvc.perform(post("/t/json").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\": \"\", \"cantidad\": 100}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Datos de entrada no válidos"))
                .andExpect(jsonPath("$.errors.length()").value(2));
    }

    @Test
    void parametroDeTipoIncorrectoEs400() throws Exception {
        mvc.perform(get("/t/id/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("El parámetro 'id' no tiene un formato válido"))
                .andExpect(content().string(not(containsString("NumberFormatException"))));
    }

    @Test
    void parametroObligatorioFaltanteEs400() throws Exception {
        mvc.perform(get("/t/obligatorio"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Falta el parámetro obligatorio 'n'"));
    }

    @Test
    void restriccionEnUnRequestParamDaDetalleSoloConNombreYMensaje() throws Exception {
        mvc.perform(get("/t/positivo").param("sucursalId", "-3"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Datos de entrada no válidos"))
                .andExpect(jsonPath("$.errors[0].campo").value("sucursalId"))
                .andExpect(jsonPath("$.errors[0].mensaje").value("Debe ser positivo"))
                .andExpect(content().string(not(containsString("-3"))));
    }

    @Test
    void conUnPathVariableConRestriccionElCuerpoInvalidoSigueDandoDetallePorCampo() throws Exception {
        mvc.perform(post("/t/mixto/0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\": \"\", \"cantidad\": 100}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Datos de entrada no válidos"))
                .andExpect(jsonPath("$.errors.length()").value(3));
    }

    @Test
    void metodoNoPermitidoEs405ConAllow() throws Exception {
        mvc.perform(post("/t/solo-get"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.message").value("Método no permitido para esta ruta"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .header().string("Allow", containsString("GET")));
    }

    @Test
    void tipoDeContenidoNoAdmitidoEs415() throws Exception {
        mvc.perform(post("/t/json").contentType(MediaType.TEXT_PLAIN).content("hola"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.message").value("Tipo de contenido no admitido"));
    }

    @Test
    void rutaInexistenteEs404ConMensajeFijo() throws Exception {
        mvc.perform(get("/t/no-existe"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Recurso no encontrado"));
    }

    @Test
    void excepcionInesperadaDa500ConCodigoDeReferenciaSinFiltrarSuMensaje() throws Exception {
        mvc.perform(get("/t/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.matchesPattern(
                                "Error interno del servidor\\. Código de referencia: [0-9a-f]{8}")))
                .andExpect(content().string(not(containsString("jdbc"))))
                .andExpect(content().string(not(containsString("CAFETERIA_APP"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))))
                .andExpect(content().string(not(containsString("at com."))));
    }

    @Test
    void violacionDeIntegridadEs409SinTextoDeOracle() throws Exception {
        mvc.perform(get("/t/integridad"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("La operación entra en conflicto con datos existentes"))
                .andExpect(content().string(not(containsString("ORA-"))))
                .andExpect(content().string(not(containsString("UQ_CLIENTES_EMAIL"))));
    }

    @Test
    void accesoDenegadoYNoAutenticadoNoSeConvierteEn500() throws Exception {
        mvc.perform(get("/t/denegado"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("No tienes permiso para esta acción"));
        mvc.perform(get("/t/noauth"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("No autenticado"));
    }

    @Test
    void responseStatusExceptionConservaSuMensajeDeNegocioYNoExponeLaCausa() throws Exception {
        mvc.perform(get("/t/stripe"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("No fue posible iniciar el pago con Stripe"))
                .andExpect(content().string(not(containsString("sk_test"))));
    }

    @Test
    void laFormaDelCuerpoNoCambia() throws Exception {
        mvc.perform(get("/t/denegado"))
                .andExpect(jsonPath("$.timestamp").exists())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.error").value("Forbidden"))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.path").value("/t/denegado"))
                .andExpect(jsonPath("$.errors").doesNotExist());
    }

    // ------- Controllers reales: la validación de parámetros se aplica sin @Validated -------

    @Test
    void elTableroRechazaUnEstadoInventadoYUnaSucursalNegativa() throws Exception {
        PedidoInternoService servicio = mock(PedidoInternoService.class);
        when(servicio.tablero("PAGADO", null)).thenReturn(List.of());
        MockMvc real = mvc(new PedidoInternoController(servicio, org.mockito.Mockito.mock(com.cafeteria.api.interno.pedido.AlcanceSucursal.class)));

        real.perform(get("/api/interno/pedidos").param("estado", "PAGADO"))
                .andExpect(status().isOk());
        real.perform(get("/api/interno/pedidos").param("estado", "'; DROP TABLE PEDIDOS; --"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].campo").value("estado"))
                .andExpect(jsonPath("$.errors[0].mensaje").value("Estado de pedido no válido"));
        real.perform(get("/api/interno/pedidos").param("sucursalId", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].campo").value("sucursalId"));
        real.perform(get("/api/interno/pedidos").param("sucursalId", "abc"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(startsWith("El parámetro 'sucursalId'")));
    }

    @Test
    void elCuerpoYElIdDelControllerRealSeValidanJuntos() throws Exception {
        PedidoInternoService servicio = mock(PedidoInternoService.class);
        MockMvc real = mvc(new PedidoInternoController(servicio, org.mockito.Mockito.mock(com.cafeteria.api.interno.pedido.AlcanceSucursal.class)));

        real.perform(put("/api/interno/pedidos/0/estado").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"estado\": \"LISTO\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].campo").value("id"));
        real.perform(post("/api/interno/pedidos/entregar").contentType(MediaType.APPLICATION_JSON)
                        .principal(new TestingAuthenticationToken("ana@ejemplo.com", "x"))
                        .content("{\"codigoRetiro\": \"RET-K7X2M9QF\"}"))
                .andExpect(status().isOk());
        real.perform(post("/api/interno/pedidos/entregar").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"codigoRetiro\": \"' OR 1=1 --\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].campo").value("codigoRetiro"));
    }
}
