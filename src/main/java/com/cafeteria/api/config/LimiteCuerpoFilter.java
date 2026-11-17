package com.cafeteria.api.config;

import com.cafeteria.api.error.RespuestaErrorJson;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Tope al tamaño del cuerpo de las peticiones. Spring no limita el de un JSON: sin
 * esto, un solo cliente podría mandar cuerpos de cientos de MB que la API leería
 * completos antes de validarlos. Los DTO son pequeños (el mayor, un pedido de 50
 * productos, pesa unos pocos KB), así que 64 KB sobran.
 *
 * - Con {@code Content-Length} mayor que el tope, responde 413 sin leer nada.
 * - Sin {@code Content-Length} (chunked), la lectura se corta al pasar el tope.
 * - Exentos de ese tope: la subida de imágenes (multipart, limitada aparte a 5 MB por
 *   {@code spring.servlet.multipart.*} y por {@code ImagenService}) y el webhook de
 *   Stripe, que tiene su propio tope mayor (1 MB) y va firmado.
 *
 * Corre antes que Spring Security (precedencia más alta), así que también protege al
 * login y al registro.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class LimiteCuerpoFilter extends OncePerRequestFilter {

    private static final long TOPE_WEBHOOK_BYTES = 1024 * 1024;
    private static final String RUTA_WEBHOOK_STRIPE = "/api/pagos/stripe/webhook";

    private final RespuestaErrorJson respuestaErrorJson;
    private final long maxBytes;

    public LimiteCuerpoFilter(RespuestaErrorJson respuestaErrorJson,
                              @Value("${app.http.max-cuerpo-bytes:65536}") long maxBytes) {
        this.respuestaErrorJson = respuestaErrorJson;
        this.maxBytes = maxBytes;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String tipo = request.getContentType();
        return tipo != null && tipo.toLowerCase(java.util.Locale.ROOT).startsWith("multipart/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long tope = request.getRequestURI().equals(RUTA_WEBHOOK_STRIPE) ? TOPE_WEBHOOK_BYTES : maxBytes;
        long declarado = request.getContentLengthLong();
        if (declarado > tope) {
            respuestaErrorJson.escribir(request, response, HttpStatus.PAYLOAD_TOO_LARGE,
                    "La petición es demasiado grande");
            return;
        }
        chain.doFilter(new CuerpoLimitado(request, tope), response);
    }

    /** Cuenta los bytes leídos y corta con IOException al superar el tope. */
    private static final class CuerpoLimitado extends HttpServletRequestWrapper {

        private final long tope;
        private ServletInputStream flujo;

        CuerpoLimitado(HttpServletRequest request, long tope) {
            super(request);
            this.tope = tope;
        }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (flujo == null) {
                flujo = new FlujoLimitado(super.getInputStream(), tope);
            }
            return flujo;
        }
    }

    private static final class FlujoLimitado extends ServletInputStream {

        private final ServletInputStream origen;
        private final long tope;
        private long leidos;

        FlujoLimitado(ServletInputStream origen, long tope) {
            this.origen = origen;
            this.tope = tope;
        }

        private void contar(long n) throws IOException {
            if (n > 0) {
                leidos += n;
                if (leidos > tope) {
                    throw new IOException("El cuerpo de la petición supera el tope permitido");
                }
            }
        }

        @Override
        public int read() throws IOException {
            int b = origen.read();
            if (b >= 0) {
                contar(1);
            }
            return b;
        }

        @Override
        public int read(byte[] buffer, int desde, int largo) throws IOException {
            int n = origen.read(buffer, desde, largo);
            contar(n);
            return n;
        }

        @Override
        public boolean isFinished() {
            return origen.isFinished();
        }

        @Override
        public boolean isReady() {
            return origen.isReady();
        }

        @Override
        public void setReadListener(ReadListener listener) {
            origen.setReadListener(listener);
        }
    }
}
