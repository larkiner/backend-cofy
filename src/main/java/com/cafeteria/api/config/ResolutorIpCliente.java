package com.cafeteria.api.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * Averigua la IP real del cliente para el rate limiting.
 *
 * En producción todo llega por ngrok -> Docker, así que {@code getRemoteAddr()}
 * es siempre la IP del proxy: sin esto el límite sería GLOBAL para todo el sitio.
 * Pero el header {@code X-Forwarded-For} lo puede mandar cualquiera, así que solo
 * se mira cuando la conexión viene de un proxy de confianza
 * ({@code app.rate-limit.proxies-confiables}, lista de CIDR), y de la cadena se
 * toma la entrada MÁS A LA DERECHA que no sea a su vez un proxy de confianza
 * (la que añadió el primer proxy nuestro; lo que haya a su izquierda lo escribió
 * el cliente y es falsificable).
 *
 * No se usa {@code server.forward-headers-strategy}: cambiaría también el esquema
 * y el host que ven otras partes de Spring. Todo el análisis de IPs es manual
 * (nunca resuelve nombres por DNS: solo acepta IPs literales).
 */
@Component
public class ResolutorIpCliente {

    private static final String XFF = "X-Forwarded-For";

    /** Una red en notación CIDR: dirección base y nº de bits del prefijo. */
    private record Cidr(byte[] red, int prefijo) {

        boolean contiene(InetAddress direccion) {
            byte[] bytes = direccion.getAddress();
            if (bytes.length != red.length) {
                return false; // IPv4 contra IPv6: nunca coinciden
            }
            int bytesCompletos = prefijo / 8;
            for (int i = 0; i < bytesCompletos; i++) {
                if (bytes[i] != red[i]) {
                    return false;
                }
            }
            int bitsSobrantes = prefijo % 8;
            if (bitsSobrantes == 0) {
                return true;
            }
            int mascara = (0xFF << (8 - bitsSobrantes)) & 0xFF;
            return (bytes[bytesCompletos] & mascara) == (red[bytesCompletos] & mascara);
        }
    }

    private final List<Cidr> proxiesConfiables;

    public ResolutorIpCliente(
            @Value("${app.rate-limit.proxies-confiables:127.0.0.0/8,::1/128,10.0.0.0/8,"
                    + "172.16.0.0/12,192.168.0.0/16}") List<String> proxiesConfiables) {
        List<Cidr> redes = new ArrayList<>();
        for (String texto : proxiesConfiables) {
            if (texto != null && !texto.isBlank()) {
                redes.add(parsearCidr(texto.trim()));
            }
        }
        this.proxiesConfiables = List.copyOf(redes);
    }

    /**
     * Clave con la que se cuenta al cliente en los límites de peticiones: su IP, pero con
     * las IPv6 agrupadas por /64 (un cliente IPv6 recibe un /64 completo y rotaría de
     * dirección en cada petición para esquivar el límite, además de llenar la memoria).
     */
    public String claveDeLimite(HttpServletRequest request) {
        return agruparIpv6(resolver(request));
    }

    /** IPv6 -> "v6/64:" + sus 4 primeros grupos; cualquier otra cosa (IPv4, texto) queda igual. */
    static String agruparIpv6(String ip) {
        InetAddress direccion = parsearIp(ip);
        if (direccion == null || direccion.getAddress().length != 16) {
            return ip;
        }
        byte[] b = direccion.getAddress();
        return String.format("v6/64:%02x%02x:%02x%02x:%02x%02x:%02x%02x",
                b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7]);
    }

    /** IP del cliente de esta petición (en forma canónica de Java), o su {@code getRemoteAddr()} tal cual. */
    public String resolver(HttpServletRequest request) {
        return resolver(request.getRemoteAddr(), cabeceraXff(request));
    }

    /**
     * @param remoteAddr IP del socket (la del último salto)
     * @param xForwardedFor valor de X-Forwarded-For (varias cabeceras unidas por coma), o null
     */
    public String resolver(String remoteAddr, String xForwardedFor) {
        InetAddress conexion = parsearIp(remoteAddr);
        if (conexion == null || !esProxyConfiable(conexion)
                || xForwardedFor == null || xForwardedFor.isBlank()) {
            return conexion != null ? conexion.getHostAddress() : String.valueOf(remoteAddr);
        }

        // De derecha a izquierda: la primera que no sea un proxy nuestro es el cliente.
        String[] cadena = xForwardedFor.split(",");
        InetAddress masIzquierda = null;
        for (int i = cadena.length - 1; i >= 0; i--) {
            InetAddress salto = parsearIp(cadena[i].trim());
            if (salto == null) {
                // Basura en la cadena: no se puede confiar en nada de lo anterior.
                return conexion.getHostAddress();
            }
            if (!esProxyConfiable(salto)) {
                return salto.getHostAddress();
            }
            masIzquierda = salto;
        }
        // Toda la cadena eran proxies internos (cliente interno): el origen es el primero.
        return masIzquierda != null ? masIzquierda.getHostAddress() : conexion.getHostAddress();
    }

    boolean esProxyConfiable(InetAddress direccion) {
        for (Cidr red : proxiesConfiables) {
            if (red.contiene(direccion)) {
                return true;
            }
        }
        return false;
    }

    private static String cabeceraXff(HttpServletRequest request) {
        Enumeration<String> valores = request.getHeaders(XFF);
        if (valores == null || !valores.hasMoreElements()) {
            return null;
        }
        // Varias cabeceras X-Forwarded-For equivalen a una lista separada por comas.
        return String.join(",", Collections.list(valores));
    }

    // ------------------------------------------------------------------
    // Análisis de IPs y CIDR a mano (solo literales, sin DNS)
    // ------------------------------------------------------------------

    private static Cidr parsearCidr(String texto) {
        String[] partes = texto.split("/", -1);
        if (partes.length > 2) {
            throw new IllegalArgumentException("CIDR no válido en app.rate-limit.proxies-confiables: " + texto);
        }
        InetAddress base = parsearIp(partes[0]);
        if (base == null) {
            throw new IllegalArgumentException("IP no válida en app.rate-limit.proxies-confiables: " + texto);
        }
        int bitsTotales = base.getAddress().length * 8;
        int prefijo = bitsTotales; // sin barra: una sola IP
        if (partes.length == 2) {
            try {
                prefijo = Integer.parseInt(partes[1]);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "Prefijo no válido en app.rate-limit.proxies-confiables: " + texto);
            }
            if (prefijo < 0 || prefijo > bitsTotales) {
                throw new IllegalArgumentException(
                        "Prefijo fuera de rango en app.rate-limit.proxies-confiables: " + texto);
            }
        }
        return new Cidr(base.getAddress(), prefijo);
    }

    /** Devuelve la IP si {@code texto} es un literal IPv4/IPv6 válido; si no, null. Nunca consulta DNS. */
    static InetAddress parsearIp(String texto) {
        if (texto == null) {
            return null;
        }
        String ip = texto.trim();
        if (ip.isEmpty() || ip.length() > 45) {
            return null;
        }
        try {
            if (ip.indexOf(':') < 0) {
                return parsearIpv4(ip);
            }
            // IPv6: solo hex, ':' y '.' (IPv4 incrustada). Sin '%' (zona) ni corchetes.
            for (int i = 0; i < ip.length(); i++) {
                char c = ip.charAt(i);
                boolean valido = c == ':' || c == '.' || Character.digit(c, 16) >= 0;
                if (!valido) {
                    return null;
                }
            }
            return InetAddress.getByName(ip); // con ':' Java lo trata siempre como literal
        } catch (UnknownHostException e) {
            return null;
        }
    }

    private static InetAddress parsearIpv4(String ip) throws UnknownHostException {
        String[] octetos = ip.split("\\.", -1);
        if (octetos.length != 4) {
            return null;
        }
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            String octeto = octetos[i];
            if (octeto.isEmpty() || octeto.length() > 3) {
                return null;
            }
            int valor = 0;
            for (int j = 0; j < octeto.length(); j++) {
                int digito = octeto.charAt(j) - '0';
                if (digito < 0 || digito > 9) {
                    return null;
                }
                valor = valor * 10 + digito;
            }
            if (valor > 255) {
                return null;
            }
            bytes[i] = (byte) valor;
        }
        return InetAddress.getByAddress(bytes);
    }
}
