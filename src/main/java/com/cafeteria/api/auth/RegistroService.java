package com.cafeteria.api.auth;

import com.cafeteria.api.auth.dto.AuthResponse;
import com.cafeteria.api.auth.dto.RegistroRequest;
import com.cafeteria.api.cliente.Cliente;
import com.cafeteria.api.cliente.ClienteRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Registro público: crea SIEMPRE un cliente. El personal (empleado/admin)
 * se da de alta desde el panel interno por un ADMIN
 * (POST /api/interno/trabajadores), no por auto-registro.
 */
@Service
@RequiredArgsConstructor
public class RegistroService {

    private final ClienteRepository clienteRepository;
    private final CredencialService credencialService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthResponse registrar(RegistroRequest request) {
        String email = CorreoElectronico.normalizar(request.email());

        if (credencialService.emailRegistrado(email)) {
            throw correoYaRegistrado(null);
        }

        PoliticaPassword.validar(request.password());

        Cliente cliente = new Cliente();
        cliente.setNombre(request.nombre().trim());
        cliente.setEmail(email);
        cliente.setTelefono(request.telefono());
        cliente.setPasswordHash(passwordEncoder.encode(request.password()));
        try {
            clienteRepository.save(cliente);
        } catch (DataIntegrityViolationException e) {
            // Dos registros simultáneos con el mismo correo: pasaron la comprobación
            // a la vez y el índice único UQ_CLIENTES_EMAIL_UPPER dejó pasar solo uno.
            throw correoYaRegistrado(e);
        }

        String rol = CredencialService.ROL_CLIENTE;
        return new AuthResponse(jwtService.generarToken(email, rol), email, rol);
    }

    private static ResponseStatusException correoYaRegistrado(Throwable causa) {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "Ya existe una cuenta con ese email", causa);
    }
}
