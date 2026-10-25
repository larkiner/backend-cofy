package com.cafeteria.api.error;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Escribe directamente en la respuesta el mismo cuerpo JSON que
 * {@link ApiExceptionHandler.ErrorResponse}, para quien responde ANTES de
 * llegar a Spring MVC (filtros de seguridad: 401, 403, 429). Ahí no hay
 * {@code @RestControllerAdvice} ni {@code response.sendError()} sirve: con
 * {@code spring.web.error.include-message=never} el texto se perdería.
 */
@Component
public class RespuestaErrorJson {

    private final JsonMapper mapper;

    public RespuestaErrorJson(JsonMapper mapper) {
        this.mapper = mapper;
    }

    public void escribir(HttpServletRequest request, HttpServletResponse response,
                         HttpStatus status, String mensaje) throws IOException {
        byte[] cuerpo = mapper.writeValueAsBytes(ApiExceptionHandler.ErrorResponse.de(
                status, mensaje, request.getRequestURI(), null));
        response.setStatus(status.value());
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentLength(cuerpo.length);
        response.getOutputStream().write(cuerpo);
    }
}
