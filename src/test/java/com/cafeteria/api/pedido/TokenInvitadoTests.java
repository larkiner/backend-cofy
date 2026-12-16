package com.cafeteria.api.pedido;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TokenInvitadoTests {

    @Test
    void generaTokensDistintosYUrlSafe() {
        String a = TokenInvitado.generar();
        String b = TokenInvitado.generar();

        assertThat(a).isNotEqualTo(b);
        assertThat(a).matches("[A-Za-z0-9_-]{43}");
    }

    @Test
    void elHashEsSha256EnHexYDeterminista() {
        String token = TokenInvitado.generar();

        assertThat(TokenInvitado.hash(token)).hasSize(64).matches("[0-9a-f]{64}");
        assertThat(TokenInvitado.hash(token)).isEqualTo(TokenInvitado.hash(token));
    }

    @Test
    void soloCoincideConSuPropioHash() {
        String token = TokenInvitado.generar();
        String hash = TokenInvitado.hash(token);

        assertThat(TokenInvitado.coincide(token, hash)).isTrue();
        assertThat(TokenInvitado.coincide(TokenInvitado.generar(), hash)).isFalse();
        assertThat(TokenInvitado.coincide(null, hash)).isFalse();
        assertThat(TokenInvitado.coincide("  ", hash)).isFalse();
        assertThat(TokenInvitado.coincide(token, null)).isFalse();
    }
}
