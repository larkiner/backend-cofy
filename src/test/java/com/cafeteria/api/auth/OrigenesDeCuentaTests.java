package com.cafeteria.api.auth;

import com.cafeteria.api.cliente.ClienteAuthRepository;
import com.cafeteria.api.cliente.ClienteRepository;
import com.cafeteria.api.interno.trabajador.TrabajadorAuthRepository;
import com.cafeteria.api.interno.trabajador.TrabajadorRepository;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Abierto/Cerrado de verdad: un tercer tipo de cuenta se agrega como otra
 * implementación de {@link OrigenCuenta} y sus cambios nunca caen en otro origen.
 */
class OrigenesDeCuentaTests {

    /** Tercer tipo de cuenta de prueba: con rol propio, distinto de CLIENTE. */
    private static final class OrigenProveedor implements OrigenCuenta {

        final List<String> guardados = new ArrayList<>();
        private final String identificador;

        OrigenProveedor(String identificador) {
            this.identificador = identificador;
        }

        @Override
        public String identificador() {
            return identificador;
        }

        @Override
        public boolean existePorEmail(String email) {
            return false;
        }

        @Override
        public Optional<Credenciales> buscarPorEmail(String email) {
            return Optional.empty();
        }

        @Override
        public void actualizarPasswordHash(Credenciales credenciales, String nuevoHash) {
            guardados.add(credenciales.email() + ":" + nuevoHash);
        }
    }

    private final ClienteRepository clientes = mock(ClienteRepository.class);
    private final TrabajadorRepository trabajadores = mock(TrabajadorRepository.class);
    private final OrigenCuenta origenCliente =
            new OrigenCuentaCliente(mock(ClienteAuthRepository.class), clientes);
    private final OrigenCuenta origenTrabajador =
            new OrigenCuentaTrabajador(mock(TrabajadorAuthRepository.class), trabajadores);
    private final OrigenProveedor origenProveedor = new OrigenProveedor("proveedor");

    private CredencialService servicio(OrigenCuenta... origenes) {
        return new CredencialService(List.of(origenes), new BCryptPasswordEncoder(4));
    }

    @Test
    void laCuentaDeUnTercerOrigenSeGuardaEnSuOrigenYNuncaEnElDelPersonal() {
        var servicio = servicio(origenCliente, origenTrabajador, origenProveedor);
        var cuenta = new Credenciales(1L, "p@ejemplo.com", "hash", "ACTIVO", "PROVEEDOR", "proveedor");

        servicio.actualizarPasswordHash(cuenta, "nuevo");

        assertThat(origenProveedor.guardados).containsExactly("p@ejemplo.com:nuevo");
        // Con el id 1 podría existir un trabajador real: no se debe tocar su fila.
        verifyNoInteractions(trabajadores, clientes);
    }

    @Test
    void laCuentaDeUnTrabajadorSigueGuardandoseEnElOrigenTrabajador() {
        var servicio = servicio(origenCliente, origenTrabajador, origenProveedor);
        var cuenta = new Credenciales(5L, "b@ejemplo.com", "hash", "ACTIVO", "BARISTA",
                OrigenCuentaTrabajador.IDENTIFICADOR);
        when(trabajadores.findById(5L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> servicio.actualizarPasswordHash(cuenta, "nuevo"))
                .isInstanceOf(ResponseStatusException.class); // el trabajador ya no existe: 401

        verify(trabajadores).findById(5L);
        assertThat(origenProveedor.guardados).isEmpty();
    }

    @Test
    void laCuentaDeUnClienteSeGuardaEnElOrigenCliente() {
        var servicio = servicio(origenCliente, origenTrabajador);
        var cuenta = new Credenciales(9L, "c@ejemplo.com", "hash", "ACTIVO", "CLIENTE",
                OrigenCuentaCliente.IDENTIFICADOR);

        servicio.actualizarPasswordHash(cuenta, "nuevo");

        verify(clientes).actualizarPasswordHash(9L, "nuevo");
        verifyNoInteractions(trabajadores);
    }

    @Test
    void unaCuentaDeUnOrigenDesconocidoDa401() {
        var servicio = servicio(origenCliente, origenTrabajador);
        var cuenta = new Credenciales(1L, "x@ejemplo.com", "hash", "ACTIVO", "CLIENTE", "otro");

        assertThatThrownBy(() -> servicio.actualizarPasswordHash(cuenta, "nuevo"))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(401));
        verifyNoInteractions(trabajadores, clientes);
    }

    @Test
    void dosOrigenesConElMismoIdentificadorSeRechazanAlArrancar() {
        var servicio = servicio(new OrigenProveedor("repetido"), new OrigenProveedor("repetido"));

        assertThatThrownBy(servicio::validarOrigenesUnicos)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("repetido");
    }

    @Test
    void losOrigenesActualesTienenIdentificadoresDistintos() {
        servicio(origenCliente, origenTrabajador).validarOrigenesUnicos(); // no lanza

        assertThat(origenCliente.identificador()).isNotEqualTo(origenTrabajador.identificador());
    }
}
