package com.cafeteria.api.config;

import com.cafeteria.api.error.RespuestaErrorJson;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Límite de altas de cuenta por IP (ventana de una hora) y agrupación de las IPv6 por /64:
 * un cliente IPv6 no puede esquivar el límite rotando de dirección. Sin Oracle.
 */
class RateLimitingRegistroTests {

    private static final class RelojManual extends Clock {
        private Instant ahora = Instant.parse("2026-11-16T12:00:00Z");

        void avanzar(Duration d) {
            ahora = ahora.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return ahora;
        }
    }

    private final RelojManual reloj = new RelojManual();
    private final ResolutorIpCliente resolutor = new ResolutorIpCliente(List.of("127.0.0.0/8", "172.16.0.0/12"));

    /** Auth por minuto muy alto: así el que corta es el límite de altas por hora. */
    private RateLimitingFilter filtro(int altasPorHora) {
        return new RateLimitingFilter(resolutor, new RespuestaErrorJson(JsonMapper.builder().build()),
                1000, 1000, 1000, Duration.ofSeconds(60), reloj, altasPorHora, Duration.ofHours(1));
    }

    private MockHttpServletResponse enviar(RateLimitingFilter f, String metodo, String ruta, String ip)
            throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(metodo, ruta);
        req.setServletPath(ruta);
        req.setRemoteAddr("172.17.0.1");
        req.addHeader("X-Forwarded-For", ip);
        MockHttpServletResponse res = new MockHttpServletResponse();
        f.doFilter(req, res, new MockFilterChain());
        return res;
    }

    @Test
    void lasAltasDeUnaMismaIpSeLimitanPorHoraConRetryAfter() throws Exception {
        RateLimitingFilter f = filtro(3);

        for (int i = 0; i < 3; i++) {
            assertThat(enviar(f, "POST", "/api/auth/registro", "198.51.100.7").getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse bloqueada = enviar(f, "POST", "/api/auth/registro", "198.51.100.7");

        assertThat(bloqueada.getStatus()).isEqualTo(429);
        assertThat(Long.parseLong(bloqueada.getHeader("Retry-After"))).isBetween(1L, 3601L);
        assertThat(bloqueada.getContentAsString()).contains("Demasiadas solicitudes");
        // otra IP sigue pudiendo registrarse
        assertThat(enviar(f, "POST", "/api/auth/registro", "198.51.100.8").getStatus()).isEqualTo(200);
    }

    @Test
    void tambienLasBarrasFinalesYLosMetodosSeContemplan() throws Exception {
        RateLimitingFilter f = filtro(1);

        enviar(f, "POST", "/api/auth/registro/", "198.51.100.7");

        assertThat(enviar(f, "POST", "/api/auth/registro", "198.51.100.7").getStatus()).isEqualTo(429);
        // un GET a la misma ruta no cuenta como alta
        assertThat(enviar(f, "GET", "/api/auth/registro", "198.51.100.9").getStatus()).isEqualTo(200);
        assertThat(enviar(f, "GET", "/api/auth/registro", "198.51.100.9").getStatus()).isEqualTo(200);
    }

    @Test
    void elLimiteDeAltasSeLevantaAlPasarLaHora() throws Exception {
        RateLimitingFilter f = filtro(1);
        enviar(f, "POST", "/api/auth/registro", "198.51.100.7");
        assertThat(enviar(f, "POST", "/api/auth/registro", "198.51.100.7").getStatus()).isEqualTo(429);

        reloj.avanzar(Duration.ofMinutes(61));

        assertThat(enviar(f, "POST", "/api/auth/registro", "198.51.100.7").getStatus()).isEqualTo(200);
    }

    @Test
    void loginYOtrasRutasNoGastanElCupoDeAltas() throws Exception {
        RateLimitingFilter f = filtro(1);

        for (int i = 0; i < 5; i++) {
            enviar(f, "POST", "/api/auth/login", "198.51.100.7");
        }

        assertThat(enviar(f, "POST", "/api/auth/registro", "198.51.100.7").getStatus()).isEqualTo(200);
    }

    @Test
    void unClienteIpv6NoEsquivaElLimiteRotandoDentroDeSuSlash64() throws Exception {
        RateLimitingFilter f = filtro(2);

        assertThat(enviar(f, "POST", "/api/auth/registro", "2001:db8:1:2:aaaa::1").getStatus()).isEqualTo(200);
        assertThat(enviar(f, "POST", "/api/auth/registro", "2001:db8:1:2:bbbb::7").getStatus()).isEqualTo(200);
        assertThat(enviar(f, "POST", "/api/auth/registro", "2001:db8:1:2:cccc::9").getStatus())
                .as("mismo /64: comparte cupo").isEqualTo(429);
        assertThat(enviar(f, "POST", "/api/auth/registro", "2001:db8:1:3::1").getStatus())
                .as("otro /64 distinto: cupo propio").isEqualTo(200);
    }

    @Test
    void laClaveDeLimiteAgrupaIpv6PeroNoTocaLasIpv4() {
        assertThat(ResolutorIpCliente.agruparIpv6("198.51.100.7")).isEqualTo("198.51.100.7");
        assertThat(ResolutorIpCliente.agruparIpv6("2001:db8:1:2:aaaa:bbbb:cccc:dddd"))
                .isEqualTo(ResolutorIpCliente.agruparIpv6("2001:db8:1:2:1:2:3:4"))
                .startsWith("v6/64:");
        assertThat(ResolutorIpCliente.agruparIpv6("no-es-una-ip")).isEqualTo("no-es-una-ip");
    }
}
