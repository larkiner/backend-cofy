package com.cafeteria.api.error;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Manejo global de errores. Da un cuerpo JSON consistente para:
 *  - {@link ResponseStatusException}: los mensajes de negocio (en español)
 *    que lanzan los servicios llegan al cliente.
 *  - errores de validación de Bean Validation, con el detalle por campo o
 *    por parámetro.
 *  - los errores de protocolo de Spring MVC (JSON mal formado, parámetro de
 *    tipo incorrecto, método o tipo de contenido no admitido, ruta inexistente).
 *  - cualquier excepción inesperada: 500 con un código de referencia.
 *
 * Nunca se expone el stack trace ni detalles internos: ni el mensaje de Jackson
 * (que nombra clases Java), ni el de Oracle/Hibernate (tablas, constraints), ni
 * el de una excepción cualquiera. El detalle completo va solo al log del servidor.
 * La forma de {@link ErrorResponse} no cambia: el frontend lee {@code message}
 * y {@code errors}.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    /** Cuerpo de error uniforme para el frontend. */
    public record ErrorResponse(
            String timestamp,
            int status,
            String error,
            String message,
            String path,
            List<CampoError> errors) {

        public record CampoError(String campo, String mensaje) {
        }

        /** Arma el cuerpo estándar; también lo usan los filtros que responden sin pasar por MVC. */
        public static ErrorResponse de(HttpStatus status, String mensaje, String path,
                                       List<CampoError> errores) {
            return new ErrorResponse(Instant.now().toString(), status.value(),
                    status.getReasonPhrase(), mensaje, path, errores);
        }
    }

    // ------------------------------------------------------------------
    // Negocio y validación
    // ------------------------------------------------------------------

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> manejarResponseStatus(
            ResponseStatusException ex, HttpServletRequest request) {
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        if (status.is5xxServerError()) {
            // El mensaje de negocio llega al cliente; la causa (p. ej. una
            // excepción de Stripe o Supabase) se queda en el log, sin su mensaje.
            Throwable causa = ex.getCause();
            log.warn("Respuesta {} en {} {}: {}{}", status.value(), request.getMethod(),
                    request.getRequestURI(), ex.getReason(),
                    causa == null ? "" : " (causa: " + causa.getClass().getName() + ")");
        }
        String mensaje = ex.getReason() != null ? ex.getReason() : status.getReasonPhrase();
        return construir(status, mensaje, request, null, null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> manejarValidacion(
            MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<ErrorResponse.CampoError> errores = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> new ErrorResponse.CampoError(fe.getField(), fe.getDefaultMessage()))
                .toList();
        return construir(HttpStatus.BAD_REQUEST, "Datos de entrada no válidos", request, errores, null);
    }

    /**
     * Restricciones en parámetros del controller (@RequestParam/@PathVariable con
     * @Positive, @Pattern...). Si el método tiene alguna, Spring también reporta
     * por aquí los errores del @Valid @RequestBody (como {@link ParameterErrors}).
     * En el detalle solo van el nombre del parámetro/campo y el mensaje de la restricción.
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse> manejarValidacionDeMetodo(
            HandlerMethodValidationException ex, HttpServletRequest request) {
        List<ErrorResponse.CampoError> errores = new ArrayList<>();
        for (ParameterValidationResult resultado : ex.getParameterValidationResults()) {
            if (resultado instanceof ParameterErrors parametro) {
                parametro.getFieldErrors().forEach(fe ->
                        errores.add(new ErrorResponse.CampoError(fe.getField(), fe.getDefaultMessage())));
                continue;
            }
            String nombre = resultado.getMethodParameter().getParameterName();
            for (MessageSourceResolvable error : resultado.getResolvableErrors()) {
                errores.add(new ErrorResponse.CampoError(
                        nombre != null ? nombre : "parametro", error.getDefaultMessage()));
            }
        }
        return construir(HttpStatus.BAD_REQUEST, "Datos de entrada no válidos", request, errores, null);
    }

    /** Validación programática ({@code @Validated} en una clase): no la usa el código hoy, pero no debe ser un 500. */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> manejarRestricciones(
            ConstraintViolationException ex, HttpServletRequest request) {
        List<ErrorResponse.CampoError> errores = new ArrayList<>();
        for (ConstraintViolation<?> violacion : ex.getConstraintViolations()) {
            String campo = null;
            for (Path.Node nodo : violacion.getPropertyPath()) {
                campo = nodo.getName();
            }
            errores.add(new ErrorResponse.CampoError(campo, violacion.getMessage()));
        }
        return construir(HttpStatus.BAD_REQUEST, "Datos de entrada no válidos", request, errores, null);
    }

    // ------------------------------------------------------------------
    // Protocolo HTTP / Spring MVC (mensajes fijos: nada de la excepción llega al cliente)
    // ------------------------------------------------------------------

    /** JSON mal formado, cuerpo ausente o tipos incompatibles. NUNCA el mensaje de Jackson. */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> manejarCuerpoIlegible(
            HttpMessageNotReadableException ex, HttpServletRequest request) {
        return construir(HttpStatus.BAD_REQUEST, "El cuerpo de la petición no es válido", request, null, null);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> manejarTipoIncorrecto(
            MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        return construir(HttpStatus.BAD_REQUEST,
                "El parámetro '" + ex.getName() + "' no tiene un formato válido", request, null, null);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ErrorResponse> manejarParametroFaltante(
            MissingServletRequestParameterException ex, HttpServletRequest request) {
        return construir(HttpStatus.BAD_REQUEST,
                "Falta el parámetro obligatorio '" + ex.getParameterName() + "'", request, null, null);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ErrorResponse> manejarCabeceraFaltante(
            MissingRequestHeaderException ex, HttpServletRequest request) {
        return construir(HttpStatus.BAD_REQUEST, "Falta una cabecera obligatoria", request, null, null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> manejarMetodoNoPermitido(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        return construir(HttpStatus.METHOD_NOT_ALLOWED, "Método no permitido para esta ruta",
                request, null, ex.getHeaders());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorResponse> manejarTipoContenido(
            HttpMediaTypeNotSupportedException ex, HttpServletRequest request) {
        return construir(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Tipo de contenido no admitido",
                request, null, ex.getHeaders());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> manejarRutaInexistente(
            NoResourceFoundException ex, HttpServletRequest request) {
        return construir(HttpStatus.NOT_FOUND, "Recurso no encontrado", request, null, null);
    }

    @ExceptionHandler({MultipartException.class, MissingServletRequestPartException.class})
    public ResponseEntity<ErrorResponse> manejarMultipart(Exception ex, HttpServletRequest request) {
        return construir(HttpStatus.BAD_REQUEST, "La petición no incluye el archivo esperado o no es válida",
                request, null, null);
    }

    /** Archivo por encima del límite de multipart: Spring lo corta antes del controller. */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ErrorResponse> manejarArchivoGrande(
            MaxUploadSizeExceededException ex, HttpServletRequest request) {
        return construir(HttpStatus.PAYLOAD_TOO_LARGE, "El archivo pesa más de 5 MB.", request, null, null);
    }

    // ------------------------------------------------------------------
    // Datos y seguridad
    // ------------------------------------------------------------------

    /**
     * Violación de integridad que ningún servicio capturó (unique, FK, check).
     * El texto de Oracle (ORA-..., nombres de tablas y constraints) solo va al log.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> manejarIntegridad(
            DataIntegrityViolationException ex, HttpServletRequest request) {
        Throwable raiz = ex.getMostSpecificCause();
        log.warn("Violación de integridad en {} {}: {}", request.getMethod(), request.getRequestURI(),
                raiz.getMessage());
        return construir(HttpStatus.CONFLICT, "La operación entra en conflicto con datos existentes",
                request, null, null);
    }

    /** Un {@code AccessDeniedException} lanzado dentro del controller no debe terminar en 500. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> manejarAccesoDenegado(
            AccessDeniedException ex, HttpServletRequest request) {
        return construir(HttpStatus.FORBIDDEN, "No tienes permiso para esta acción", request, null, null);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> manejarNoAutenticado(
            AuthenticationException ex, HttpServletRequest request) {
        return construir(HttpStatus.UNAUTHORIZED, "No autenticado", request, null, null);
    }

    // ------------------------------------------------------------------
    // Red de seguridad
    // ------------------------------------------------------------------

    /**
     * Cualquier otra excepción. Al cliente solo le llega un código de referencia;
     * el detalle completo (con su stack trace) se registra con ese mismo código
     * para poder cruzarlos al investigar.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> manejarInesperada(Exception ex, HttpServletRequest request) {
        // Excepciones de Spring MVC que no tienen handler propio arriba (406, etc.):
        // conservan su código de estado, pero con un mensaje genérico.
        if (ex instanceof org.springframework.web.ErrorResponse respuestaSpring) {
            HttpStatusCode codigo = respuestaSpring.getStatusCode();
            if (codigo.is4xxClientError()) {
                HttpStatus status = HttpStatus.valueOf(codigo.value());
                return construir(status, mensajeGenerico(status), request, null, respuestaSpring.getHeaders());
            }
        }
        String referencia = UUID.randomUUID().toString().substring(0, 8);
        log.error("Error no controlado [ref={}] en {} {}", referencia, request.getMethod(),
                request.getRequestURI(), ex);
        return construir(HttpStatus.INTERNAL_SERVER_ERROR,
                "Error interno del servidor. Código de referencia: " + referencia, request, null, null);
    }

    private static String mensajeGenerico(HttpStatus status) {
        return switch (status) {
            case NOT_ACCEPTABLE -> "Formato de respuesta no disponible";
            case NOT_FOUND -> "Recurso no encontrado";
            default -> "La petición no es válida";
        };
    }

    private ResponseEntity<ErrorResponse> construir(HttpStatus status, String mensaje,
                                                    HttpServletRequest request,
                                                    List<ErrorResponse.CampoError> errores,
                                                    HttpHeaders cabeceras) {
        ErrorResponse cuerpo = ErrorResponse.de(status, mensaje, request.getRequestURI(), errores);
        ResponseEntity.BodyBuilder respuesta = ResponseEntity.status(status);
        if (cabeceras != null && !cabeceras.isEmpty()) {
            respuesta.headers(cabeceras);
        }
        return respuesta.body(cuerpo);
    }
}
