package com.cafeteria.api.config;

import com.cafeteria.api.error.RespuestaErrorJson;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rate limiting simple (ventana fija en memoria) con tres límites, todos por
 * minuto y configurables ({@code app.rate-limit.*}):
 *
 *  a) Auth sensible por IP: login, registro y cambio de contraseña (10). Frena la
 *     fuerza bruta de credenciales.
 *  b) General por IP: todo {@code /api/**} (300).
 *  c) General por usuario autenticado, por el email del JWT (120): un token no
 *     sirve para saturar la API aunque rote de IP.
 *  d) Creación de pedidos de invitado por IP (10): es pública, y sin tope
 *     cualquiera llenaría la cola de pedidos pendientes.
 *
 * La IP la resuelve {@link ResolutorIpCliente} (detrás de ngrok/Docker la IP del
 * socket es siempre la del proxy). El bloqueo por cuenta del login (emails con
 * contraseña errónea repetida) vive en {@code IntentosLoginService}.
 *
 * Se ejecuta DENTRO de la cadena de Spring Security, justo después de
 * {@code JwtAuthFilter} (así ya conoce al usuario); su auto-registro como filtro
 * de servlet se desactiva en {@link SecurityConfig}. Exentos: preflight CORS
 * (OPTIONS), el webhook de Stripe (lo llama Stripe, firmado) y /error.
 *
 * En memoria a propósito, coherente con el resto del proyecto (una sola
 * instancia). Para varias instancias, sustituir por un contador
 * compartido (Redis) o un rate limiter en el gateway.
 */
@Component
public class RateLimitingFilter extends OncePerRequestFilter {

    private static final String MENSAJE = "Demasiadas solicitudes. Espera un momento e inténtalo de nuevo.";
    private static final String PREFIJO_API = "/api/";
    private static final String RUTA_WEBHOOK_STRIPE = "/api/pagos/stripe/webhook";
    /** Cota de memoria: nº máximo de claves (IPs o usuarios) rastreadas a la vez por límite. */
    private static final int MAX_CLAVES = 10_000;
    /** Mínimo entre dos barridos de ventanas vencidas, para que un tope lleno no cueste O(n) por petición. */
    private static final Duration ENTRE_BARRIDOS = Duration.ofSeconds(5);

    private record Contador(Instant inicioVentana, int conteo) {
    }

    /** Resultado de contar una petición: ¿pasa? y, si no, cuánto falta para que acabe la ventana. */
    private record Veredicto(boolean excedido, long segundosRestantes) {
    }

    private final Map<String, Contador> authPorIp = new ConcurrentHashMap<>();
    private final Map<String, Contador> generalPorIp = new ConcurrentHashMap<>();
    private final Map<String, Contador> porUsuario = new ConcurrentHashMap<>();
    /** Altas de cuenta por IP (ventana larga, aparte de la de auth sensible). */
    private final Map<String, Contador> registroPorIp = new ConcurrentHashMap<>();
    /** Creación de pedidos de invitado por IP (aparte: no gasta el cupo del login). */
    private final Map<String, Contador> invitadoPorIp = new ConcurrentHashMap<>();
    private volatile Instant ultimoBarrido = Instant.EPOCH;

    private final ResolutorIpCliente resolutorIp;
    private final RespuestaErrorJson respuestaErrorJson;
    private final int maxAuthPorIp;
    private final int maxGeneralPorIp;
    private final int maxPorUsuario;
    private final int maxRegistroPorIp;
    private final Duration ventanaRegistro;
    private final Duration ventana;
    private final Clock reloj;

    @Autowired
    public RateLimitingFilter(ResolutorIpCliente resolutorIp,
                              RespuestaErrorJson respuestaErrorJson,
                              @Value("${app.rate-limit.auth-por-ip:10}") int maxAuthPorIp,
                              @Value("${app.rate-limit.general-por-ip:300}") int maxGeneralPorIp,
                              @Value("${app.rate-limit.por-usuario:120}") int maxPorUsuario,
                              @Value("${app.rate-limit.ventana-segundos:60}") long ventanaSegundos,
                              @Value("${app.rate-limit.registro-por-ip:20}") int maxRegistroPorIp,
                              @Value("${app.rate-limit.registro-ventana-segundos:3600}") long ventanaRegistroSegundos) {
        this(resolutorIp, respuestaErrorJson, maxAuthPorIp, maxGeneralPorIp, maxPorUsuario,
                Duration.ofSeconds(ventanaSegundos), Clock.systemUTC(),
                maxRegistroPorIp, Duration.ofSeconds(ventanaRegistroSegundos));
    }

    /** Para pruebas: permite fijar el reloj (límite de altas por defecto: 20 por hora). */
    RateLimitingFilter(ResolutorIpCliente resolutorIp, RespuestaErrorJson respuestaErrorJson,
                       int maxAuthPorIp, int maxGeneralPorIp, int maxPorUsuario,
                       Duration ventana, Clock reloj) {
        this(resolutorIp, respuestaErrorJson, maxAuthPorIp, maxGeneralPorIp, maxPorUsuario,
                ventana, reloj, 20, Duration.ofHours(1));
    }

    /** Para pruebas: permite fijar el reloj y el límite de altas. */
    RateLimitingFilter(ResolutorIpCliente resolutorIp, RespuestaErrorJson respuestaErrorJson,
                       int maxAuthPorIp, int maxGeneralPorIp, int maxPorUsuario,
                       Duration ventana, Clock reloj,
                       int maxRegistroPorIp, Duration ventanaRegistro) {
        this.resolutorIp = resolutorIp;
        this.respuestaErrorJson = respuestaErrorJson;
        this.maxAuthPorIp = maxAuthPorIp;
        this.maxGeneralPorIp = maxGeneralPorIp;
        this.maxPorUsuario = maxPorUsuario;
        this.maxRegistroPorIp = maxRegistroPorIp;
        this.ventanaRegistro = ventanaRegistro;
        this.ventana = ventana;
        this.reloj = reloj;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true; // preflight CORS: no lleva credenciales y el navegador no reintenta
        }
        String ruta = ruta(request);
        return !ruta.startsWith(PREFIJO_API) || ruta.equals(RUTA_WEBHOOK_STRIPE);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        String ip = resolutorIp.claveDeLimite(request);
        Instant ahora = reloj.instant();
        barrerSiHaceFalta(ahora);

        Veredicto veredicto = null;
        if (esAuthSensible(request)) {
            veredicto = contar(authPorIp, ip, maxAuthPorIp, ahora, ventana);
        }
        // Altas de cuenta: además del tope por minuto, uno por hora (frena la
        // enumeración de correos y la creación masiva de cuentas desde una IP).
        if ((veredicto == null || !veredicto.excedido()) && esRegistro(request)) {
            veredicto = contar(registroPorIp, ip, maxRegistroPorIp, ahora, ventanaRegistro);
        }
        if (veredicto == null && esPedidoInvitado(request)) {
            veredicto = contar(invitadoPorIp, ip, maxAuthPorIp, ahora, ventana);
        }
        if (veredicto == null || !veredicto.excedido()) {
            veredicto = contar(generalPorIp, ip, maxGeneralPorIp, ahora, ventana);
        }
        String usuario = usuarioAutenticado();
        if (!veredicto.excedido() && usuario != null) {
            veredicto = contar(porUsuario, usuario, maxPorUsuario, ahora, ventana);
        }

        if (veredicto.excedido()) {
            response.setHeader("Retry-After", String.valueOf(veredicto.segundosRestantes()));
            respuestaErrorJson.escribir(request, response, HttpStatus.TOO_MANY_REQUESTS, MENSAJE);
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static boolean esRegistro(HttpServletRequest request) {
        String ruta = ruta(request);
        while (ruta.length() > 1 && ruta.endsWith("/")) {
            ruta = ruta.substring(0, ruta.length() - 1);
        }
        return "POST".equalsIgnoreCase(request.getMethod()) && ruta.equals("/api/auth/registro");
    }

    private static boolean esPedidoInvitado(HttpServletRequest request) {
        String ruta = ruta(request);
        while (ruta.length() > 1 && ruta.endsWith("/")) {
            ruta = ruta.substring(0, ruta.length() - 1);
        }
        return "POST".equalsIgnoreCase(request.getMethod()) && ruta.equals("/api/pedidos-invitado");
    }

    /** POST login/registro y PUT password: los que se pueden usar para adivinar credenciales. */
    private static boolean esAuthSensible(HttpServletRequest request) {
        String metodo = request.getMethod();
        String ruta = ruta(request);
        while (ruta.length() > 1 && ruta.endsWith("/")) {
            ruta = ruta.substring(0, ruta.length() - 1);
        }
        return ("POST".equalsIgnoreCase(metodo)
                && (ruta.equals("/api/auth/login") || ruta.equals("/api/auth/registro")))
                || ("PUT".equalsIgnoreCase(metodo) && ruta.equals("/api/auth/password"));
    }

    /**
     * Ruta ya decodificada y normalizada por el contenedor (servletPath + pathInfo),
     * no la URI cruda: {@code /api/auth/%6Cogin} llega a Spring como {@code /api/auth/login}
     * y no debe escapar al límite estricto.
     */
    private static String ruta(HttpServletRequest request) {
        String servlet = request.getServletPath();
        String info = request.getPathInfo();
        String ruta = (servlet == null ? "" : servlet) + (info == null ? "" : info);
        return ruta.isEmpty() ? request.getRequestURI() : ruta;
    }

    /** Email del JWT validado por JwtAuthFilter, o null si la petición es anónima. */
    private static String usuarioAutenticado() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return null;
        }
        String nombre = auth.getName();
        return nombre == null || nombre.isBlank() ? null : nombre.toLowerCase(java.util.Locale.ROOT);
    }

    private Veredicto contar(Map<String, Contador> contadores, String clave, int maximo,
                             Instant ahora, Duration duracion) {
        Contador actualizado = contadores.compute(clave, (k, actual) -> {
            if (actual == null || ventanaExpirada(actual, ahora, duracion)) {
                return new Contador(ahora, 1);
            }
            return new Contador(actual.inicioVentana(), actual.conteo() + 1);
        });
        if (actualizado.conteo() <= maximo) {
            return new Veredicto(false, 0);
        }
        long restantes = Duration.between(ahora, actualizado.inicioVentana().plus(duracion)).toSeconds() + 1;
        return new Veredicto(true, Math.max(1, restantes));
    }

    /** Cota de memoria: al superar el tope, descarta las ventanas vencidas (como máximo cada 5 s). */
    private void barrerSiHaceFalta(Instant ahora) {
        if (authPorIp.size() <= MAX_CLAVES && generalPorIp.size() <= MAX_CLAVES
                && porUsuario.size() <= MAX_CLAVES && registroPorIp.size() <= MAX_CLAVES
                && invitadoPorIp.size() <= MAX_CLAVES) {
            return;
        }
        if (ultimoBarrido.plus(ENTRE_BARRIDOS).isAfter(ahora)) {
            return;
        }
        ultimoBarrido = ahora;
        for (Map<String, Contador> contadores : List.of(authPorIp, generalPorIp, porUsuario, invitadoPorIp)) {
            contadores.values().removeIf(c -> ventanaExpirada(c, ahora, ventana));
        }
        registroPorIp.values().removeIf(c -> ventanaExpirada(c, ahora, ventanaRegistro));
    }

    private static boolean ventanaExpirada(Contador contador, Instant ahora, Duration duracion) {
        return contador.inicioVentana().plus(duracion).isBefore(ahora);
    }
}
