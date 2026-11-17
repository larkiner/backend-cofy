package com.cafeteria.api.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Secreto, vida del token, emisor/audiencia, claims obligatorios y rol conocido. Sin Oracle. */
class JwtServiceTests {

    private static final String SECRETO = "clave-de-prueba-de-al-menos-32-bytes-ok!";
    private final JwtService jwt = new JwtService(SECRETO, 3_600_000);
    private final SecretKey llave = Keys.hmacShaKeyFor(SECRETO.getBytes(StandardCharsets.UTF_8));

    // ------------------------- secreto y vida -------------------------

    @Test
    void unSecretoCortoImpideArrancar() {
        assertThatThrownBy(() -> new JwtService("corto", 3_600_000))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void unSecretoDePlantillaImpideArrancar() {
        assertThatThrownBy(() -> new JwtService("genera-un-secreto-largo-y-aleatorio", 3_600_000))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("plantilla");
        assertThatThrownBy(() -> new JwtService("cambia-esto-por-una-fuerte-y-unica-123456", 3_600_000))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void laVidaDelTokenDebeSerPositivaYDeComoMuchoSieteDias() {
        assertThatThrownBy(() -> new JwtService(SECRETO, 0)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtService(SECRETO, -5)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new JwtService(SECRETO, 8L * 24 * 3_600_000))
                .isInstanceOf(IllegalStateException.class);
        new JwtService(SECRETO, 7L * 24 * 3_600_000); // el máximo se acepta
    }

    // ------------------------- emisión y lectura -------------------------

    @Test
    void elTokenLlevaEmisorAudienciaIdentificadorYRol() {
        Claims claims = jwt.validar(jwt.generarToken("ana@ejemplo.com", "CLIENTE"));

        assertThat(claims.getSubject()).isEqualTo("ana@ejemplo.com");
        assertThat(claims.get("rol", String.class)).isEqualTo("CLIENTE");
        assertThat(claims.getIssuer()).isEqualTo(JwtService.EMISOR);
        assertThat(claims.getAudience()).containsExactly(JwtService.AUDIENCIA);
        assertThat(claims.getId()).isNotBlank();
        assertThat(claims.getExpiration()).isAfter(claims.getIssuedAt());
    }

    @Test
    void noSeEmiteUnTokenConUnRolDesconocido() {
        assertThatThrownBy(() -> jwt.generarToken("ana@ejemplo.com", "SUPERUSUARIO"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> jwt.generarToken("ana@ejemplo.com", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // ------------------------- tokens que no deben servir -------------------------

    private io.jsonwebtoken.JwtBuilder base() {
        Date ahora = new Date();
        return Jwts.builder()
                .id("abc")
                .issuer(JwtService.EMISOR)
                .audience().add(JwtService.AUDIENCIA).and()
                .subject("ana@ejemplo.com")
                .claim("rol", "CLIENTE")
                .issuedAt(ahora)
                .expiration(new Date(ahora.getTime() + 60_000));
    }

    @Test
    void elTokenBienFormadoYFirmadoConNuestraLlaveSirve() {
        assertThat(jwt.validar(base().signWith(llave).compact()).getSubject()).isEqualTo("ana@ejemplo.com");
    }

    @Test
    void unTokenFirmadoConOtraLlaveSeRechaza() {
        SecretKey otra = Keys.hmacShaKeyFor("otra-clave-distinta-de-mas-de-32-bytes-xyz".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> jwt.validar(base().signWith(otra).compact())).isInstanceOf(JwtException.class);
    }

    @Test
    void unTokenSinFirmaAlgNoneSeRechaza() {
        String sinFirma = base().compact(); // sin signWith: alg=none
        assertThatThrownBy(() -> jwt.validar(sinFirma)).isInstanceOf(JwtException.class);

        // y el mismo ataque a mano: cabecera alg=none y firma vacía
        String cabecera = Base64.getUrlEncoder().withoutPadding().encodeToString("{\"alg\":\"none\"}".getBytes());
        String cuerpo = sinFirma.split("\\.")[1];
        assertThatThrownBy(() -> jwt.validar(cabecera + "." + cuerpo + ".")).isInstanceOf(JwtException.class);
    }

    @Test
    void unTokenManipuladoSeRechaza() {
        String token = jwt.generarToken("ana@ejemplo.com", "CLIENTE");
        String[] partes = token.split("\\.");
        String adminFalso = Base64.getUrlEncoder().withoutPadding().encodeToString(
                "{\"sub\":\"ana@ejemplo.com\",\"rol\":\"ADMIN\"}".getBytes());

        assertThatThrownBy(() -> jwt.validar(partes[0] + "." + adminFalso + "." + partes[2]))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void unTokenVencidoSeRechaza() {
        Date pasado = new Date(System.currentTimeMillis() - 120_000);
        String vencido = base().issuedAt(new Date(pasado.getTime() - 60_000)).expiration(pasado)
                .signWith(llave).compact();
        assertThatThrownBy(() -> jwt.validar(vencido)).isInstanceOf(JwtException.class);
    }

    @Test
    void unTokenDeOtraAplicacionConLaMismaLlaveSeRechaza() {
        assertThatThrownBy(() -> jwt.validar(base().issuer("otra-app").signWith(llave).compact()))
                .isInstanceOf(JwtException.class);
        String sinAudiencia = Jwts.builder().id("abc").issuer(JwtService.EMISOR).subject("ana@ejemplo.com")
                .claim("rol", "CLIENTE").issuedAt(new Date()).expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(llave).compact();
        assertThatThrownBy(() -> jwt.validar(sinAudiencia)).isInstanceOf(JwtException.class);
    }

    @Test
    void unTokenSinClaimsObligatoriosOConRolInventadoSeRechaza() {
        assertThatThrownBy(() -> jwt.validar(base().id(null).signWith(llave).compact()))
                .as("sin jti").isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> jwt.validar(base().subject(null).signWith(llave).compact()))
                .as("sin sub").isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> jwt.validar(base().expiration(null).signWith(llave).compact()))
                .as("sin exp (valdría para siempre)").isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> jwt.validar(base().claim("rol", "SUPERUSUARIO").signWith(llave).compact()))
                .as("rol inventado").isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> jwt.validar(base().claim("rol", null).signWith(llave).compact()))
                .as("sin rol").isInstanceOf(JwtException.class);
    }
}
