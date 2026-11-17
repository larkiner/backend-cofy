package com.cafeteria.api.config;

import com.cafeteria.api.auth.CredencialService;
import com.cafeteria.api.auth.Credenciales;
import com.cafeteria.api.auth.InvalidacionSesionService;
import com.cafeteria.api.auth.JwtAuthFilter;
import com.cafeteria.api.auth.JwtService;
import com.cafeteria.api.auth.OrigenCuenta;
import com.cafeteria.api.auth.TokenBlacklistService;
import com.cafeteria.api.auth.VigenciaCuentaService;
import com.cafeteria.api.error.RespuestaErrorJson;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * El cableado REAL de la seguridad: SecurityConfig, JwtAuthFilter, VigenciaCuentaService y
 * CredencialService (con su PasswordEncoder, que define SecurityConfig). Si alguno depende
 * de otro en círculo, Spring no arranca la API; esta prueba lo detecta sin Oracle (solo el
 * origen de cuentas es simulado). Es la prueba que habría atrapado el ciclo
 * SecurityConfig -> JwtAuthFilter -> VigenciaCuentaService -> CredencialService -> PasswordEncoder.
 */
@WebMvcTest(controllers = ArranqueSeguridadTests.Prueba.class)
@Import({SecurityConfig.class, RateLimitingFilter.class, ResolutorIpCliente.class,
        RespuestaErrorJson.class, JwtAuthFilter.class, JwtService.class,
        TokenBlacklistService.class, InvalidacionSesionService.class,
        VigenciaCuentaService.class, CredencialService.class, ArranqueSeguridadTests.Prueba.class})
@TestPropertySource(properties = {
        "app.jwt.secret=clave-de-prueba-de-al-menos-32-bytes-ok!",
        "app.jwt.expiration-ms=3600000",
        "app.cors.allowed-origins=https://app.ejemplo.com"
})
class ArranqueSeguridadTests {

    @RestController
    static class Prueba {
        @GetMapping("/api/pedidos")
        ResponseEntity<String> misPedidos() {
            return ResponseEntity.ok("ok");
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;
    @MockitoBean OrigenCuenta origen;

    @Test
    void elContextoArrancaYLaVigenciaDeLaCuentaSeComprueba() throws Exception {
        String token = jwt.generarToken("ana@ejemplo.com", "CLIENTE");
        when(origen.buscarPorEmail("ana@ejemplo.com")).thenReturn(Optional.of(
                new Credenciales(1L, "ana@ejemplo.com", "hash", "ACTIVO", "CLIENTE", "cliente")));

        mvc.perform(get("/api/pedidos").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void siLaCuentaYaNoExisteElTokenDa401() throws Exception {
        String token = jwt.generarToken("fantasma@ejemplo.com", "CLIENTE");
        when(origen.buscarPorEmail("fantasma@ejemplo.com")).thenReturn(Optional.empty());

        mvc.perform(get("/api/pedidos").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }
}
