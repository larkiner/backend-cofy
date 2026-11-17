package com.cafeteria.api.config;

import com.cafeteria.api.error.RespuestaErrorJson;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Tope al tamaño del cuerpo de las peticiones (JSON 64 KB, webhook 1 MB, multipart exento). */
class LimiteCuerpoFilterTests {

    private final LimiteCuerpoFilter filtro =
            new LimiteCuerpoFilter(new RespuestaErrorJson(JsonMapper.builder().build()), 1024);

    private static MockHttpServletRequest peticion(String ruta, String tipo, byte[] cuerpo) {
        MockHttpServletRequest r = new MockHttpServletRequest("POST", ruta);
        r.setRequestURI(ruta);
        r.setContentType(tipo);
        r.setContent(cuerpo);
        return r;
    }

    @Test
    void uncuerpoPequenoPasa() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain cadena = new MockFilterChain();

        filtro.doFilter(peticion("/api/auth/login", "application/json", new byte[200]), res, cadena);

        assertThat(cadena.getRequest()).isNotNull();
        assertThat(res.getStatus()).isEqualTo(200);
    }

    @Test
    void uncuerpoDeclaradoMasGrandeQueElTopeDa413SinLlegarAlControlador() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain cadena = new MockFilterChain();

        filtro.doFilter(peticion("/api/auth/registro", "application/json", new byte[5000]), res, cadena);

        assertThat(cadena.getRequest()).as("no pasó a la cadena").isNull();
        assertThat(res.getStatus()).isEqualTo(413);
        assertThat(res.getContentAsString(StandardCharsets.UTF_8)).contains("demasiado grande");
    }

    @Test
    void sinContentLengthLaLecturaSeCortaAlSuperarElTope() throws Exception {
        MockHttpServletRequest req = peticion("/api/pedidos", "application/json", new byte[5000]);
        req.setContent(new byte[5000]);
        // simula "Transfer-Encoding: chunked": el servidor no conoce el largo de antemano
        HttpServletRequest sinLargo = new jakarta.servlet.http.HttpServletRequestWrapper(req) {
            @Override
            public long getContentLengthLong() {
                return -1;
            }
        };
        AtomicReference<IOException> error = new AtomicReference<>();
        MockHttpServletResponse res = new MockHttpServletResponse();

        filtro.doFilter(sinLargo, res, (rq, rs) -> {
            try {
                rq.getInputStream().readAllBytes();
            } catch (IOException e) {
                error.set(e);
            }
        });

        assertThat(error.get()).isNotNull().hasMessageContaining("supera el tope");
    }

    @Test
    void lasSubidasMultipartSeExcluyenDeEsteTope() throws Exception {
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain cadena = new MockFilterChain();

        filtro.doFilter(peticion("/api/interno/imagenes", "multipart/form-data; boundary=x", new byte[50_000]),
                res, cadena);

        assertThat(cadena.getRequest()).isNotNull();
    }

    @Test
    void elWebhookDeStripeTieneUnTopeMayor() throws Exception {
        MockFilterChain cadena = new MockFilterChain();
        filtro.doFilter(peticion("/api/pagos/stripe/webhook", "application/json", new byte[50_000]),
                new MockHttpServletResponse(), cadena);
        assertThat(cadena.getRequest()).as("50 KB pasan en el webhook").isNotNull();

        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain cadena2 = new MockFilterChain();
        filtro.doFilter(peticion("/api/pagos/stripe/webhook", "application/json", new byte[1_100_000]),
                res, cadena2);
        assertThat(cadena2.getRequest()).isNull();
        assertThat(res.getStatus()).isEqualTo(413);
    }

    @Test
    void elFlujoCuentaLosBytesLeidosDeVerdad() throws Exception {
        assertThatThrownBy(() -> {
            MockHttpServletRequest req = peticion("/api/x", "application/json", new byte[2000]);
            HttpServletRequest sinLargo = new jakarta.servlet.http.HttpServletRequestWrapper(req) {
                @Override
                public long getContentLengthLong() {
                    return -1;
                }
            };
            filtro.doFilter(sinLargo, new MockHttpServletResponse(), (rq, rs) -> {
                var in = rq.getInputStream();
                while (in.read() >= 0) {
                    // leer byte a byte
                }
            });
        }).isInstanceOf(IOException.class);
    }
}
