package com.cafeteria.api.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Resolución de la IP real del cliente detrás de proxies. No necesita Oracle
 * ni contexto de Spring.
 */
class ResolutorIpClienteTests {

    private final ResolutorIpCliente resolutor = new ResolutorIpCliente(List.of(
            "127.0.0.0/8", "::1/128", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"));

    @Test
    void sinCabeceraUsaLaIpDelSocket() {
        assertThat(resolutor.resolver("203.0.113.9", null)).isEqualTo("203.0.113.9");
        assertThat(resolutor.resolver("172.17.0.1", "")).isEqualTo("172.17.0.1");
    }

    @Test
    void proxyConfiableConUnaSolaIpUsaLaDelCliente() {
        // ngrok -> Docker: el socket es la puerta de enlace de Docker
        assertThat(resolutor.resolver("172.17.0.1", "198.51.100.7")).isEqualTo("198.51.100.7");
    }

    @Test
    void conVariosSaltosTomaLaMasALaDerechaQueNoEsProxyConfiable() {
        // El cliente escribió "1.1.1.1" a la izquierda; el primer proxy nuestro añadió 198.51.100.7.
        assertThat(resolutor.resolver("172.17.0.1", "1.1.1.1, 198.51.100.7, 10.0.0.5"))
                .isEqualTo("198.51.100.7");
    }

    @Test
    void laSuplantacionDesdeUnaIpPublicaSeIgnora() {
        // Quien conecta directo desde Internet no puede elegir su IP con X-Forwarded-For.
        assertThat(resolutor.resolver("203.0.113.50", "1.2.3.4")).isEqualTo("203.0.113.50");
        assertThat(resolutor.resolver("203.0.113.50", "10.0.0.1, 1.2.3.4")).isEqualTo("203.0.113.50");
    }

    @Test
    void siTodaLaCadenaSonProxiesInternosDevuelveLaMasALaIzquierda() {
        assertThat(resolutor.resolver("127.0.0.1", "192.168.1.20, 10.0.0.5")).isEqualTo("192.168.1.20");
    }

    @Test
    void entradaBasuraEnLaCadenaCaeALaIpDelSocket() {
        assertThat(resolutor.resolver("172.17.0.1", "198.51.100.7, no-es-una-ip"))
                .isEqualTo("172.17.0.1");
        assertThat(resolutor.resolver("172.17.0.1", "999.1.1.1")).isEqualTo("172.17.0.1");
        assertThat(resolutor.resolver("172.17.0.1", "evil.example.com")).isEqualTo("172.17.0.1");
    }

    @Test
    void ipv6SeAdmiteEnElSocketYEnLaCadena() {
        assertThat(resolutor.resolver("::1", "2001:db8::7")).isEqualTo("2001:db8:0:0:0:0:0:7");
        assertThat(resolutor.resolver("0:0:0:0:0:0:0:1", "2001:db8::7, ::1"))
                .isEqualTo("2001:db8:0:0:0:0:0:7");
        // Un cliente IPv6 público que se presenta directo no puede suplantar a nadie.
        assertThat(resolutor.resolver("2001:db8::99", "1.2.3.4")).isEqualTo("2001:db8:0:0:0:0:0:99");
    }

    @Test
    void ipv6MapeadaAIpv4CoincideConElCidrIpv4() {
        assertThat(resolutor.resolver("::ffff:172.17.0.1", "198.51.100.7")).isEqualTo("198.51.100.7");
    }

    @Test
    void ipv6NoCoincideConCidrIpv4() {
        // 2001:db8::/32 no es ninguno de los proxies configurados
        assertThat(resolutor.resolver("2001:db8::1", "198.51.100.7")).isEqualTo("2001:db8:0:0:0:0:0:1");
    }

    @Test
    void respetaLosLimitesDelPrefijoCidr() {
        ResolutorIpCliente estrecho = new ResolutorIpCliente(List.of("10.1.2.0/24", "192.0.2.5"));
        assertThat(estrecho.resolver("10.1.2.200", "8.8.8.8")).isEqualTo("8.8.8.8");
        assertThat(estrecho.resolver("10.1.3.1", "8.8.8.8")).isEqualTo("10.1.3.1");   // fuera del /24
        assertThat(estrecho.resolver("192.0.2.5", "8.8.8.8")).isEqualTo("8.8.8.8");   // IP suelta = /32
        assertThat(estrecho.resolver("192.0.2.6", "8.8.8.8")).isEqualTo("192.0.2.6");
        // prefijo que no cae en frontera de byte
        ResolutorIpCliente ancho = new ResolutorIpCliente(List.of("172.16.0.0/12"));
        assertThat(ancho.resolver("172.31.255.255", "8.8.8.8")).isEqualTo("8.8.8.8");
        assertThat(ancho.resolver("172.32.0.1", "8.8.8.8")).isEqualTo("172.32.0.1");
    }

    @Test
    void lasVariasCabecerasXffSeTratanComoUnaLista() {
        MockHttpServletRequest peticion = new MockHttpServletRequest();
        peticion.setRemoteAddr("172.17.0.1");
        peticion.addHeader("X-Forwarded-For", "1.1.1.1");
        peticion.addHeader("X-Forwarded-For", "198.51.100.7");

        assertThat(resolutor.resolver(peticion)).isEqualTo("198.51.100.7");
    }

    @Test
    void unCidrMalConfiguradoHaceFallarElArranque() {
        assertThatThrownBy(() -> new ResolutorIpCliente(List.of("10.0.0.0/33")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResolutorIpCliente(List.of("no-es-ip/8")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
