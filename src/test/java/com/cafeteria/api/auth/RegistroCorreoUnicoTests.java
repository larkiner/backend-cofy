package com.cafeteria.api.auth;

import com.cafeteria.api.auth.dto.RegistroRequest;
import com.cafeteria.api.cliente.Cliente;
import com.cafeteria.api.cliente.ClienteRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Un correo ya registrado no puede volver a registrarse: ni con otras mayúsculas, ni con
 * espacios, ni con un alias {@code +etiqueta}; ni en la carrera de dos altas simultáneas.
 * Sin Oracle: los orígenes de cuenta son en memoria.
 */
class RegistroCorreoUnicoTests {

    /** Origen en memoria con la misma semántica que los repositorios (sin distinguir mayúsculas). */
    private static final class OrigenEnMemoria implements OrigenCuenta {
        private final String id;
        final List<String> correos = new ArrayList<>();

        OrigenEnMemoria(String id, String... existentes) {
            this.id = id;
            for (String c : existentes) {
                correos.add(c.toLowerCase(Locale.ROOT));
            }
        }

        @Override
        public String identificador() {
            return id;
        }

        @Override
        public boolean existePorEmail(String email) {
            return correos.contains(email.toLowerCase(Locale.ROOT));
        }

        @Override
        public boolean existeConEtiqueta(String parteLocal, String dominioConArroba) {
            return correos.stream().anyMatch(c ->
                    c.startsWith(parteLocal.toLowerCase(Locale.ROOT) + "+")
                            && c.endsWith(dominioConArroba.toLowerCase(Locale.ROOT)));
        }

        @Override
        public Optional<Credenciales> buscarPorEmail(String email) {
            return Optional.empty();
        }

        @Override
        public void actualizarPasswordHash(Credenciales credenciales, String nuevoHash) {
        }
    }

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final ClienteRepository clientes = mock(ClienteRepository.class);
    private final JwtService jwt = new JwtService("clave-de-prueba-de-al-menos-32-bytes-ok!", 3_600_000);
    private final OrigenEnMemoria cliente = new OrigenEnMemoria("cliente", "ana@ejemplo.com", "luis+tienda@ejemplo.com");
    private final OrigenEnMemoria personal = new OrigenEnMemoria("trabajador", "jefe@cafe.com");
    private final RegistroService servicio = new RegistroService(clientes,
            new CredencialService(List.of(cliente, personal), encoder), encoder, jwt);

    private static RegistroRequest alta(String email) {
        return new RegistroRequest("Ana", email, "3001234567", "Clave-Segura-9");
    }

    private void rechazaConConflicto(String email) {
        assertThatThrownBy(() -> servicio.registrar(alta(email)))
                .as(email)
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        verify(clientes, never()).save(any());
    }

    @Test
    void elMismoCorreoNoSePuedeRegistrarDosVeces() {
        rechazaConConflicto("ana@ejemplo.com");
    }

    @Test
    void lasMayusculasYLosEspaciosNoCreanOtraCuenta() {
        rechazaConConflicto("ANA@Ejemplo.COM");
        rechazaConConflicto("  ana@ejemplo.com  ");
    }

    @Test
    void unAliasConEtiquetaDeUnaCuentaExistenteSeRechaza() {
        rechazaConConflicto("ana+promo@ejemplo.com");
        rechazaConConflicto("ana+otra+cosa@ejemplo.com");
    }

    @Test
    void elCorreoSinEtiquetaSeRechazaSiYaExisteConEtiqueta() {
        rechazaConConflicto("luis@ejemplo.com");
        rechazaConConflicto("luis+otra@ejemplo.com");
    }

    @Test
    void unCorreoDelPersonalTampocoSePuedeRegistrarComoCliente() {
        rechazaConConflicto("JEFE@cafe.com");
        rechazaConConflicto("jefe+cliente@cafe.com");
    }

    @Test
    void otroDominioOUnNombreParecidoSiSePuedenRegistrar() {
        when(clientes.save(any())).thenAnswer(i -> i.getArgument(0));

        assertThat(servicio.registrar(alta("ana@otro.com")).email()).isEqualTo("ana@otro.com");
        assertThat(servicio.registrar(alta("anabel@ejemplo.com")).email()).isEqualTo("anabel@ejemplo.com");
        assertThat(servicio.registrar(alta("Nueva.Persona@Ejemplo.com")).email())
                .isEqualTo("nueva.persona@ejemplo.com");
    }

    @Test
    void sinEtiquetaNoSeInventaUnAliasConElSimboloMasAlFinalDelDominio() {
        // "ana@ejemplo.com+x" no es un alias de ana: no hay arroba antes del +
        assertThat(CorreoElectronico.canonico("ana@ejemplo.com")).isEqualTo("ana@ejemplo.com");
        assertThat(CorreoElectronico.canonico("ana+x@ejemplo.com")).isEqualTo("ana@ejemplo.com");
        assertThat(CorreoElectronico.canonico("+x@ejemplo.com")).isEqualTo("+x@ejemplo.com");
    }

    @Test
    void dosAltasSimultaneasLasDecideElIndiceUnicoYLaPerdedoraRecibe409() {
        when(clientes.save(any(Cliente.class))).thenThrow(
                new DataIntegrityViolationException("ORA-00001: restricción única (UQ_CLIENTES_EMAIL_UPPER)"));

        assertThatThrownBy(() -> servicio.registrar(alta("nuevo@ejemplo.com")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> {
                    assertThat(e.getStatusCode().value()).isEqualTo(409);
                    // la respuesta no filtra nada de Oracle
                    assertThat(e.getReason()).isEqualTo("Ya existe una cuenta con ese email");
                });
    }

    @Test
    void elCorreoSeGuardaNormalizadoSinImportarElIdiomaDelServidor() {
        Locale anterior = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR")); // en turco "I".toLowerCase() = "ı"
        try {
            assertThat(CorreoElectronico.normalizar(" ISABEL@EJEMPLO.COM ")).isEqualTo("isabel@ejemplo.com");
        } finally {
            Locale.setDefault(anterior);
        }
    }
}
