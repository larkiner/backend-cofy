package com.cafeteria.api.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Lee el header "Authorization: Bearer <token>" en cada petición.
 * Si el token es válido, registra al usuario en el contexto de
 * seguridad; si no hay token o es inválido, la petición sigue como
 * anónima (y las rutas protegidas devolverán 401).
 */
@Component
@RequiredArgsConstructor
public class JwtAuthFilter extends OncePerRequestFilter {

    private static final String BEARER = "Bearer ";

    private final JwtService jwtService;
    private final RevocacionTokens tokenBlacklistService;
    private final InvalidacionSesiones invalidacionSesionService;
    private final VigenciaCuenta vigenciaCuenta;

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        String header = request.getHeader("Authorization");

        if (header != null && header.startsWith(BEARER)) {
            try {
                Claims claims = jwtService.validar(header.substring(BEARER.length()));

                if (tokenBlacklistService.estaRevocado(claims.getId())) {
                    throw new JwtException("Token revocado (logout)");
                }

                String email = claims.getSubject();
                String rol = claims.get("rol", String.class);

                if (invalidacionSesionService.tokenInvalidado(email, claims.getIssuedAt())) {
                    throw new JwtException("Token invalidado (cambio de contraseña)");
                }

                if (!vigenciaCuenta.vigente(email, rol)) {
                    throw new JwtException("La cuenta ya no está activa o cambió de rol");
                }

                var authentication = new UsernamePasswordAuthenticationToken(
                        email,
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + rol)));
                SecurityContextHolder.getContext().setAuthentication(authentication);
            } catch (JwtException e) {
                SecurityContextHolder.clearContext();
            }
        }

        filterChain.doFilter(request, response);
    }
}
