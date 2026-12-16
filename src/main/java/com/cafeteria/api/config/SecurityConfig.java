package com.cafeteria.api.config;

import com.cafeteria.api.auth.JwtAuthFilter;
import com.cafeteria.api.error.RespuestaErrorJson;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Matriz de autorización por rol (el rol viaja en el JWT):
 *
 *  PÚBLICO ......... menú, sucursales, registro (POST), login (POST) y compra
 *                    sin registro (/api/pedidos-invitado, acceso por token)
 *  Autenticado ..... logout y cambio de contraseña (cualquier rol; sin token => 401)
 *  CLIENTE ......... su perfil, sus pedidos y pagos
 *  Personal ........ tablero de pedidos, entrega, su perfil y turnos
 *  SUPERVISOR/ADMIN  métricas y creación de turnos
 *  ADMIN ........... inventario (productos y categorías)
 */
@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String[] ROLES_PERSONAL =
            {"BARISTA", "CAJERO", "SUPERVISOR", "ADMIN"};

    private final JwtAuthFilter jwtAuthFilter;
    private final RateLimitingFilter rateLimitingFilter;
    private final RespuestaErrorJson respuestaErrorJson;

    /**
     * Orígenes permitidos del frontend (separados por coma, configurables por entorno).
     * Se validan al arrancar (ver {@link OrigenesCors}). En producción NO debe incluirse
     * http://localhost:4200 (hallazgo SEG-14).
     */
    @Value("${app.cors.allowed-origins}")
    private List<String> allowedOrigins;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            // API REST sin sesiones de servidor: CSRF no aplica
            .csrf(csrf -> csrf.disable())
            .cors(Customizer.withDefaults())
            // Cabeceras de seguridad. La API solo devuelve JSON, nunca HTML que
            // ejecute scripts, asi que una CSP "default-src 'none'" es segura y
            // reduce el impacto de un XSS. X-Content-Type-Options: nosniff y
            // X-Frame-Options: DENY vienen ademas por defecto de Spring Security.
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(
                    "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"))
                .referrerPolicy(ref -> ref.policy(
                    ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                .frameOptions(frame -> frame.deny())
                // HSTS: el navegador solo hablara por HTTPS (surte efecto cuando
                // la API se sirve tras TLS; inofensivo en HTTP de desarrollo).
                .httpStrictTransportSecurity(hsts -> hsts
                    .includeSubDomains(true)
                    .maxAgeInSeconds(31_536_000)))
            .sessionManagement(session ->
                session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                // ---------- Público ----------
                // /error debe ser público: si no, cualquier error (p. ej. una
                // validación 400) en una petición sin token se reenvía a /error,
                // vuelve a pasar por seguridad y se enmascara como 401 sin cuerpo.
                .requestMatchers("/error").permitAll()
                .requestMatchers("/api/pagos/stripe/webhook").permitAll()
                // Solo estos dos endpoints de auth son públicos (hallazgo BAC-02):
                // logout y cambio de contraseña exigen token, y sin él dan 401.
                .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/registro").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/auth/logout").authenticated()
                .requestMatchers(HttpMethod.PUT, "/api/auth/password").authenticated()
                .requestMatchers("/api/menu/**", "/api/sucursales/**").permitAll()
                // Compra sin registro: pública, pero cada pedido solo se paga o
                // consulta con su token (X-Pedido-Token). Ver PedidoInvitadoController.
                .requestMatchers("/api/pedidos-invitado/**").permitAll()
                // ---------- Clientes ----------
                .requestMatchers("/api/clientes/**", "/api/pedidos/**").hasRole("CLIENTE")
                // ---------- Solo ADMIN: inventario (y subida de las fotos de producto) ----------
                .requestMatchers("/api/interno/productos/**", "/api/interno/categorias/**",
                        "/api/interno/imagenes/**").hasRole("ADMIN")
                // ---------- Solo ADMIN: alta de personal ----------
                .requestMatchers(HttpMethod.POST, "/api/interno/trabajadores").hasRole("ADMIN")
                // ---------- Supervisor/Admin: métricas, directorio y asignación de turnos ----------
                .requestMatchers("/api/interno/metricas/**").hasAnyRole("SUPERVISOR", "ADMIN")
                .requestMatchers("/api/interno/trabajadores").hasAnyRole("SUPERVISOR", "ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/interno/turnos").hasAnyRole("SUPERVISOR", "ADMIN")
                // ---------- Cualquier rol del personal ----------
                .requestMatchers("/api/interno/**").hasAnyRole(ROLES_PERSONAL)
                // ---------- Resto: autenticado ----------
                .anyRequest().authenticated())
            // Sin token (o inválido) en ruta protegida => 401, no 403. Se escribe el
            // JSON a mano (misma forma que ErrorResponse): con
            // spring.web.error.include-message=never, sendError() perdería el texto.
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((request, response, authException) ->
                    respuestaErrorJson.escribir(request, response,
                        HttpStatus.UNAUTHORIZED, "No autenticado"))
                .accessDeniedHandler((request, response, accessDeniedException) ->
                    respuestaErrorJson.escribir(request, response,
                        HttpStatus.FORBIDDEN, "No tienes permiso para esta acción")))
            // Valida el JWT antes del resto de la cadena de seguridad
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
            // Rate limiting justo después: necesita al usuario ya autenticado por el JWT
            .addFilterAfter(rateLimitingFilter, JwtAuthFilter.class);
        return http.build();
    }

    /**
     * JwtAuthFilter y RateLimitingFilter son {@code @Component} (Boot los registraría
     * también como filtros de servlet, ejecutándolos dos veces y el de rate limiting
     * ANTES de conocer al usuario). Solo deben correr dentro de la cadena de Spring
     * Security. Métodos estáticos para no instanciar esta configuración antes de tiempo.
     */
    @Bean
    static FilterRegistrationBean<JwtAuthFilter> jwtAuthFilterSinRegistroDeServlet(JwtAuthFilter filtro) {
        FilterRegistrationBean<JwtAuthFilter> registro = new FilterRegistrationBean<>(filtro);
        registro.setEnabled(false);
        return registro;
    }

    @Bean
    static FilterRegistrationBean<RateLimitingFilter> rateLimitingFilterSinRegistroDeServlet(
            RateLimitingFilter filtro) {
        FilterRegistrationBean<RateLimitingFilter> registro = new FilterRegistrationBean<>(filtro);
        registro.setEnabled(false);
        return registro;
    }

    /**
     * BCrypt: mismo algoritmo con el que se guardan los password_hash. Es {@code static}
     * a propósito: el JwtAuthFilter (que esta configuración necesita para armar la cadena)
     * depende de servicios que usan el PasswordEncoder; si el bean fuera de instancia, crearlo
     * exigiría esta misma configuración, que aún se está creando (ciclo, la API no arranca).
     */
    @Bean
    public static PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * CORS del frontend Angular. Solo para {@code /api/**}; métodos y cabeceras
     * explícitos (los que el frontend usa de verdad: Authorization por el
     * interceptor de sesión, ngrok-skip-browser-warning por el del túnel,
     * Content-Type/Accept por HttpClient). Sin credenciales: el token viaja en
     * un header, no en cookies.
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(OrigenesCors.validar(allowedOrigins));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));
        config.setAllowedHeaders(List.of(
                "Authorization", "Content-Type", "Accept", "ngrok-skip-browser-warning",
                "X-Pedido-Token"));
        config.setExposedHeaders(List.of("Retry-After"));
        config.setAllowCredentials(false);
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }
}
