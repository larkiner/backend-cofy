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
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * La cadena de seguridad REAL (SecurityConfig + JwtAuthFilter + RateLimitingFilter)
 * con controllers y servicios simulados: 401/403 en JSON, autorización de logout y
 * password, CORS y registro único de los filtros. No necesita Oracle (es un slice
 * web, sin JPA ni datasources).
 */
@WebMvcTest(controllers = {AuthController.class, PedidoInternoController.class})
@Import({SecurityConfig.class, RateLimitingFilter.class, ResolutorIpCliente.class,
        RespuestaErrorJson.class, JwtAuthFilter.class, JwtService.class,
        TokenBlacklistService.class, InvalidacionSesionService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=clave-de-prueba-de-al-menos-32-bytes-ok!",
        "app.jwt.expiration-ms=3600000",
        "app.cors.allowed-origins=https://app.ejemplo.com, http://localhost:4200",
        "app.rate-limit.auth-por-ip=1000",
        "app.rate-limit.general-por-ip=1000",
        "app.rate-limit.por-usuario=1000"
})
class SeguridadMvcTests {

    private static final String ORIGEN = "https://app.ejemplo.com";

    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @Autowired ApplicationContext contexto;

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

    private String bearer(String email, String rol) {
        return "Bearer " + jwt.generarToken(email, rol);
    }

    // ---------------------------- 401 / 403 en JSON ----------------------------

    @Test
    void rutaProtegidaSinTokenDa401ConJson() throws Exception {
        mvc.perform(get("/api/interno/pedidos"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"))
                .andExpect(jsonPath("$.message").value("No autenticado"))
                .andExpect(jsonPath("$.path").value("/api/interno/pedidos"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void rolSinPermisoDa403ConJson() throws Exception {
        mvc.perform(get("/api/interno/pedidos").header(HttpHeaders.AUTHORIZATION, bearer("ana@ejemplo.com", "CLIENTE")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value("No tienes permiso para esta acción"));
    }

    @Test
    void personalAutorizadoPasa() throws Exception {
        mvc.perform(get("/api/interno/pedidos").header(HttpHeaders.AUTHORIZATION, bearer("luis@ejemplo.com", "BARISTA")))
                .andExpect(status().isOk());
    }

    @Test
    void tokenBasuraSeTrataComoAnonimo() throws Exception {
        mvc.perform(get("/api/interno/pedidos").header(HttpHeaders.AUTHORIZATION, "Bearer no.es.un.jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("No autenticado"));
    }

    // ---------------------------- BAC-02: logout y password ----------------------------

    @Test
    void logoutSinTokenDa401NoUn500() throws Exception {
        mvc.perform(post("/api/auth/logout"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("No autenticado"));
    }

    @Test
    void cambioDePasswordSinTokenDa401NoUn400() throws Exception {
        mvc.perform(put("/api/auth/password").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"passwordActual\":\"a\",\"passwordNueva\":\"Clave-Segura-9\"}"))
                .andExpect(status().isUnauthorized());
        // incluso con un cuerpo inválido: primero se autentica
        mvc.perform(put("/api/auth/password").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void logoutConTokenFunciona() throws Exception {
        mvc.perform(post("/api/auth/logout").header(HttpHeaders.AUTHORIZATION, bearer("ana@ejemplo.com", "CLIENTE")))
                .andExpect(status().isNoContent());
    }

    @Test
    void loginYRegistroSiguenPublicos() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ana@ejemplo.com\",\"password\":\"x\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/auth/registro").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"Ana\",\"email\":\"ana@ejemplo.com\","
                                + "\"telefono\":\"3001234567\",\"password\":\"Clave-Segura-9\"}"))
                .andExpect(status().isCreated());
    }

    // ---------------------------- CORS ----------------------------

    @Test
    void preflightPermitidoDeclaraSoloLoNecesario() throws Exception {
        mvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, ORIGEN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                                "authorization,content-type,ngrok-skip-browser-warning"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGEN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, "GET,POST,PUT,DELETE"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_MAX_AGE, "3600"))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }

    @Test
    void preflightConOrigenMetodoOCabeceraNoPermitidosSeRechaza() throws Exception {
        mvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://evil.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
                .andExpect(status().isForbidden());
        mvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, ORIGEN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "PATCH"))
                .andExpect(status().isForbidden());
        mvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, ORIGEN)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "x-cabecera-rara"))
                .andExpect(status().isForbidden());
    }

    @Test
    void laRespuestaExponeRetryAfterYNoUsaCredenciales() throws Exception {
        mvc.perform(get("/api/interno/pedidos").header(HttpHeaders.ORIGIN, ORIGEN))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ORIGEN))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, "Retry-After"))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    // ---------------------------- registro de filtros ----------------------------

    @Test
    void losFiltrosSoloCorrenDentroDeLaCadenaDeSpringSecurity() {
        @SuppressWarnings("rawtypes")
        List<FilterRegistrationBean> registros =
                contexto.getBeansOfType(FilterRegistrationBean.class).values().stream().toList();
        List<jakarta.servlet.Filter> deshabilitados = registros.stream()
                .filter(r -> !r.isEnabled()).map(FilterRegistrationBean::getFilter).toList();

        assertThat(deshabilitados).hasAtLeastOneElementOfType(JwtAuthFilter.class);
        assertThat(deshabilitados).hasAtLeastOneElementOfType(RateLimitingFilter.class);
    }
}
