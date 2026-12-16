package com.cafeteria.api.config;

import com.cafeteria.api.auth.AuthController;
import com.cafeteria.api.auth.InvalidacionSesionService;
import com.cafeteria.api.auth.JwtAuthFilter;
import com.cafeteria.api.auth.JwtService;
import com.cafeteria.api.auth.PasswordService;
import com.cafeteria.api.auth.RegistroService;
import com.cafeteria.api.auth.SesionService;
import com.cafeteria.api.auth.VigenciaCuenta;
import com.cafeteria.api.auth.TokenBlacklistService;
import com.cafeteria.api.error.RespuestaErrorJson;
import com.cafeteria.api.interno.pedido.AlcanceSucursal;
import com.cafeteria.api.interno.pedido.PedidoInternoController;
import com.cafeteria.api.interno.pedido.PedidoInternoService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * El rate limiting dentro de la cadena real de Spring Security: límite estricto de
 * auth por IP real (X-Forwarded-For desde un proxy de confianza) y límite por usuario
 * autenticado por JWT. No necesita Oracle.
 */
@WebMvcTest(controllers = {AuthController.class, PedidoInternoController.class})
@Import({SecurityConfig.class, RateLimitingFilter.class, ResolutorIpCliente.class,
        RespuestaErrorJson.class, JwtAuthFilter.class, JwtService.class,
        TokenBlacklistService.class, InvalidacionSesionService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=clave-de-prueba-de-al-menos-32-bytes-ok!",
        "app.jwt.expiration-ms=3600000",
        "app.cors.allowed-origins=https://app.ejemplo.com",
        "app.rate-limit.auth-por-ip=2",
        "app.rate-limit.general-por-ip=1000",
        "app.rate-limit.por-usuario=3"
})
class SeguridadRateLimitMvcTests {

    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;

    @MockitoBean RegistroService registroService;
    @MockitoBean SesionService sesionService;
    @MockitoBean PasswordService passwordService;
    @MockitoBean PedidoInternoService pedidoInternoService;
    @MockitoBean AlcanceSucursal alcanceSucursal;
    @MockitoBean VigenciaCuenta vigenciaCuenta;

    @org.junit.jupiter.api.BeforeEach
    void cuentasVigentes() {
        org.mockito.Mockito.when(vigenciaCuenta.vigente(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any())).thenReturn(true);
    }

    private MockHttpServletRequestBuilder login(String ipCliente) {
        // MockMvc llega desde 127.0.0.1 (proxy de confianza): se usa X-Forwarded-For
        return post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .header("X-Forwarded-For", ipCliente)
                .content("{\"email\":\"ana@ejemplo.com\",\"password\":\"x\"}");
    }

    @Test
    void laCompraSinRegistroEsPublicaPermiteElHeaderDelTokenYSeLimitaPorIp() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .options("/api/pedidos-invitado/1")
                        .header(HttpHeaders.ORIGIN, "https://app.ejemplo.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "X-Pedido-Token"))
                .andExpect(status().isOk());

        // Sin controlador cargado en esta prueba: 404 demuestra que seguridad la deja pasar.
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/pedidos-invitado").header("X-Forwarded-For", "198.51.100.9"))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(post("/api/pedidos-invitado").header("X-Forwarded-For", "198.51.100.9"))
                .andExpect(status().isTooManyRequests());
        // No gasta el cupo del login.
        mvc.perform(login("198.51.100.9")).andExpect(status().isOk());
    }

    @Test
    void elLoginSeLimitaPorIpRealYDevuelve429ConJsonYRetryAfter() throws Exception {
        mvc.perform(login("198.51.100.1")).andExpect(status().isOk());
        mvc.perform(login("198.51.100.1")).andExpect(status().isOk());

        mvc.perform(login("198.51.100.1"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.message")
                        .value("Demasiadas solicitudes. Espera un momento e inténtalo de nuevo."))
                .andExpect(jsonPath("$.path").value("/api/auth/login"));

        // otro visitante detrás del mismo proxy no queda bloqueado
        mvc.perform(login("198.51.100.2")).andExpect(status().isOk());
    }

    @Test
    void elUsuarioAutenticadoTieneSuPropioLimite() throws Exception {
        String token = "Bearer " + jwt.generarToken("luis@ejemplo.com", "BARISTA");
        for (int i = 0; i < 3; i++) {
            mvc.perform(get("/api/interno/pedidos").header(HttpHeaders.AUTHORIZATION, token)
                            .header("X-Forwarded-For", "198.51.100." + (50 + i)))
                    .andExpect(status().isOk());
        }

        mvc.perform(get("/api/interno/pedidos").header(HttpHeaders.AUTHORIZATION, token)
                        .header("X-Forwarded-For", "198.51.100.99"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));

        // un anónimo desde otra IP no comparte ese contador
        mvc.perform(get("/api/interno/pedidos").header("X-Forwarded-For", "198.51.100.77"))
                .andExpect(status().isUnauthorized());
    }
}
