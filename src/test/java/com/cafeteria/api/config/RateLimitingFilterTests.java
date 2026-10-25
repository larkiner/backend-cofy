package com.cafeteria.api.config;

import com.cafeteria.api.error.RespuestaErrorJson;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Límites por IP y por usuario del filtro, sin contexto de Spring ni Oracle. */
class RateLimitingFilterTests {

    /** Reloj que avanza solo cuando el test lo pide. */
    private static final class RelojManual extends Clock {
        private Instant ahora = Instant.parse("2026-10-25T12:00:00Z");

        void avanzar(Duration d) {
            ahora = ahora.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return ahora;
        }
    }

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final RelojManual reloj = new RelojManual();
    private final ResolutorIpCliente resolutor = new ResolutorIpCliente(List.of("127.0.0.0/8", "172.16.0.0/12"));

    private RateLimitingFilter filtro(int authPorIp, int generalPorIp, int porUsuario) {
        return new RateLimitingFilter(resolutor, new RespuestaErrorJson(mapper),
                authPorIp, generalPorIp, porUsuario, Duration.ofSeconds(60), reloj);
    }

    @AfterEach
    void limpiarContexto() {
        SecurityContextHolder.clearContext();
    }

    private static MockHttpServletRequest peticion(String metodo, String ruta, String ipCliente) {
        MockHttpServletRequest r = new MockHttpServletRequest(metodo, ruta);
        r.setServletPath(ruta);
        r.setRemoteAddr("172.17.0.1"); // proxy de Docker
        if (ipCliente != null) {
            r.addHeader("X-Forwarded-For", ipCliente);
        }
        return r;
    }

    private static boolean pasa(RateLimitingFilter f, MockHttpServletRequest req, MockHttpServletResponse res)
            throws Exception {
        MockFilterChain cadena = new MockFilterChain();
        f.doFilter(req, res, cadena);
        return cadena.getRequest() != null;
    }

    private MockHttpServletResponse enviar(RateLimitingFilter f, String metodo, String ruta, String ip)
            throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        pasa(f, peticion(metodo, ruta, ip), res);
        return res;
    }

    @Test
    void loginPorIpSeLimitaAlDecimoIntento() throws Exception {
        RateLimitingFilter f = filtro(10, 300, 120);

        for (int i = 1; i <= 10; i++) {
            assertThat(enviar(f, "POST", "/api/auth/login", "198.51.100.7").getStatus())
                    .as("intento %d", i).isEqualTo(200);
        }
        MockHttpServletResponse bloqueada = enviar(f, "POST", "/api/auth/login", "198.51.100.7");

        assertThat(bloqueada.getStatus()).isEqualTo(429);
    }

    @Test
    void cadaIpRealTieneSuPropioContadorAunqueTodasLleguenPorElMismoProxy() throws Exception {
        RateLimitingFilter f = filtro(2, 300, 120);

        enviar(f, "POST", "/api/auth/login", "198.51.100.1");
        enviar(f, "POST", "/api/auth/login", "198.51.100.1");
        assertThat(enviar(f, "POST", "/api/auth/login", "198.51.100.1").getStatus()).isEqualTo(429);

        // Otra persona detrás del mismo ngrok no se ve afectada (antes el límite era global).
        assertThat(enviar(f, "POST", "/api/auth/login", "198.51.100.2").getStatus()).isEqualTo(200);
    }

    @Test
    void registroYCambioDePasswordTambienSonAuthSensible() throws Exception {
        RateLimitingFilter f = filtro(1, 300, 120);

        assertThat(enviar(f, "POST", "/api/auth/registro", "198.51.100.3").getStatus()).isEqualTo(200);
        assertThat(enviar(f, "POST", "/api/auth/registro", "198.51.100.3").getStatus()).isEqualTo(429);
        assertThat(enviar(f, "PUT", "/api/auth/password", "198.51.100.4").getStatus()).isEqualTo(200);
        assertThat(enviar(f, "PUT", "/api/auth/password", "198.51.100.4").getStatus()).isEqualTo(429);
    }

    @Test
    void elLimiteEstrictoDeAuthNoAfectaARutasNormales() throws Exception {
        RateLimitingFilter f = filtro(1, 300, 120);

        for (int i = 0; i < 20; i++) {
            assertThat(enviar(f, "GET", "/api/menu", "198.51.100.5").getStatus()).isEqualTo(200);
        }
        // un GET a /api/auth/login no es el login (POST): tampoco cuenta como auth sensible
        for (int i = 0; i < 5; i++) {
            assertThat(enviar(f, "GET", "/api/auth/login", "198.51.100.5").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void logoutNoCuentaComoAuthSensible() throws Exception {
        RateLimitingFilter f = filtro(1, 300, 120);

        for (int i = 0; i < 5; i++) {
            assertThat(enviar(f, "POST", "/api/auth/logout", "198.51.100.6").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void limiteGeneralPorIpParaTodoApi() throws Exception {
        RateLimitingFilter f = filtro(10, 5, 120);

        for (int i = 0; i < 5; i++) {
            assertThat(enviar(f, "GET", "/api/menu", "198.51.100.8").getStatus()).isEqualTo(200);
        }
        assertThat(enviar(f, "GET", "/api/sucursales", "198.51.100.8").getStatus()).isEqualTo(429);
    }

    @Test
    void limitePorUsuarioAutenticadoAunqueCambieDeIp() throws Exception {
        RateLimitingFilter f = filtro(10, 300, 3);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "ana@ejemplo.com", null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))));

        assertThat(enviar(f, "GET", "/api/pedidos", "198.51.100.10").getStatus()).isEqualTo(200);
        assertThat(enviar(f, "GET", "/api/pedidos", "198.51.100.11").getStatus()).isEqualTo(200);
        assertThat(enviar(f, "GET", "/api/pedidos", "198.51.100.12").getStatus()).isEqualTo(200);
        assertThat(enviar(f, "GET", "/api/pedidos", "198.51.100.13").getStatus()).isEqualTo(429);

        // otro usuario sigue pudiendo
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "luis@ejemplo.com", null, List.of(new SimpleGrantedAuthority("ROLE_CLIENTE"))));
        assertThat(enviar(f, "GET", "/api/pedidos", "198.51.100.14").getStatus()).isEqualTo(200);
    }

    @Test
    void elUsuarioAnonimoNoTieneLimitePorUsuario() throws Exception {
        RateLimitingFilter f = filtro(10, 300, 1);
        SecurityContextHolder.getContext().setAuthentication(
                new AnonymousAuthenticationToken("clave", "anonymousUser",
                        AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        for (int i = 0; i < 10; i++) {
            assertThat(enviar(f, "GET", "/api/menu", "198.51.100.15").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void preflightWebhookDeStripeYErrorEstanExentos() throws Exception {
        RateLimitingFilter f = filtro(1, 1, 1);

        for (int i = 0; i < 10; i++) {
            assertThat(enviar(f, "OPTIONS", "/api/auth/login", "198.51.100.20").getStatus()).isEqualTo(200);
            assertThat(enviar(f, "POST", "/api/pagos/stripe/webhook", "198.51.100.20").getStatus())
                    .isEqualTo(200);
            assertThat(enviar(f, "GET", "/error", "198.51.100.20").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void laRutaCodificadaNoEvadeElLimiteEstricto() throws Exception {
        RateLimitingFilter f = filtro(1, 300, 120);

        // El contenedor entrega servletPath ya decodificado (/api/auth/login) aunque la URI cruda sea otra.
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/%6Cogin");
        req.setServletPath("/api/auth/login");
        req.setRemoteAddr("203.0.113.40");
        MockHttpServletResponse primera = new MockHttpServletResponse();
        pasa(f, req, primera);

        MockHttpServletRequest req2 = new MockHttpServletRequest("POST", "/api/auth/login");
        req2.setServletPath("/api/auth/login");
        req2.setRemoteAddr("203.0.113.40");
        MockHttpServletResponse segunda = new MockHttpServletResponse();
        pasa(f, req2, segunda);

        assertThat(primera.getStatus()).isEqualTo(200);
        assertThat(segunda.getStatus()).isEqualTo(429);
    }

    @Test
    void respuesta429EsJsonConRetryAfterYLaFormaDeErrorResponse() throws Exception {
        RateLimitingFilter f = filtro(1, 300, 120);
        enviar(f, "POST", "/api/auth/login", "198.51.100.30");
        reloj.avanzar(Duration.ofSeconds(20));

        MockHttpServletResponse res = enviar(f, "POST", "/api/auth/login", "198.51.100.30");

        assertThat(res.getStatus()).isEqualTo(429);
        assertThat(res.getContentType()).startsWith("application/json");
        assertThat(Integer.parseInt(res.getHeader("Retry-After"))).isBetween(39, 41);
        JsonNode cuerpo = mapper.readTree(res.getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertThat(cuerpo.get("status").asInt()).isEqualTo(429);
        assertThat(cuerpo.get("error").asString()).isEqualTo("Too Many Requests");
        assertThat(cuerpo.get("message").asString())
                .isEqualTo("Demasiadas solicitudes. Espera un momento e inténtalo de nuevo.");
        assertThat(cuerpo.get("path").asString()).isEqualTo("/api/auth/login");
        assertThat(cuerpo.has("timestamp")).isTrue();
        assertThat(cuerpo.has("errors")).isTrue();
    }

    @Test
    void laVentanaSeReiniciaAlVencer() throws Exception {
        RateLimitingFilter f = filtro(1, 300, 120);
        enviar(f, "POST", "/api/auth/login", "198.51.100.31");
        assertThat(enviar(f, "POST", "/api/auth/login", "198.51.100.31").getStatus()).isEqualTo(429);

        reloj.avanzar(Duration.ofSeconds(61));

        assertThat(enviar(f, "POST", "/api/auth/login", "198.51.100.31").getStatus()).isEqualTo(200);
    }

    @Test
    void siSeBloqueaNoSigueHaciaLaCadena() throws Exception {
        RateLimitingFilter f = filtro(1, 300, 120);
        enviar(f, "POST", "/api/auth/login", "198.51.100.32");

        MockHttpServletResponse res = new MockHttpServletResponse();
        boolean paso = pasa(f, peticion("POST", "/api/auth/login", "198.51.100.32"), res);

        assertThat(paso).isFalse();
    }
}
