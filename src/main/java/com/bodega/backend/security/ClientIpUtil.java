package com.bodega.backend.security;

import jakarta.servlet.http.HttpServletRequest;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.regex.Pattern;

/**
 * Utilidad de Extracción y Validación de IP de Cliente.
 * Soporta proxies inversos y CDNs de confianza (Cloudflare, Render, Nginx)
 * previniendo falsificación directa de cabeceras desde clientes no confiables.
 */
public final class ClientIpUtil {

    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^(?:(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])\\.){3}(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])$"
    );
    private static final Pattern IPV6_CHAR_PATTERN = Pattern.compile("^[0-9a-fA-F:]+(?:%[0-9a-zA-Z._-]+)?$");

    private ClientIpUtil() {}

    public static String extractClientIp(HttpServletRequest request) {
        if (request == null) return "unknown_ip";

        String remote = request.getRemoteAddr();
        String cleanRemote = (remote != null && isValidIp(remote.trim())) ? remote.trim() : null;

        // Solo aceptar cabeceras de proxy si el salto TCP directo proviene de un proxy interno/privado/CGNAT
        if (cleanRemote == null || isTrustedProxyIp(cleanRemote)) {
            // 1. X-Forwarded-For: tomar el primer IP válido desde la derecha que no sea proxy interno
            String xf = request.getHeader("X-Forwarded-For");
            if (xf != null && !xf.isBlank()) {
                String[] ips = xf.split(",");
                String fallbackValid = null;
                for (int i = ips.length - 1; i >= 0; i--) {
                    String candidate = ips[i].trim();
                    if (isValidIp(candidate)) {
                        fallbackValid = candidate;
                        if (!isTrustedProxyIp(candidate)) {
                            return candidate;
                        }
                    }
                }
                if (fallbackValid != null) {
                    return fallbackValid;
                }
            }

            // 2. Cabeceras estándar de CDN/Proxy si fueron inyectadas por proxy confiable
            String cfIp = request.getHeader("CF-Connecting-IP");
            if (cfIp != null && !cfIp.isBlank() && isValidIp(cfIp.trim())) {
                return cfIp.trim();
            }

            String trueClientIp = request.getHeader("True-Client-IP");
            if (trueClientIp != null && !trueClientIp.isBlank() && isValidIp(trueClientIp.trim())) {
                return trueClientIp.trim();
            }

            String xRealIp = request.getHeader("X-Real-IP");
            if (xRealIp != null && !xRealIp.isBlank() && isValidIp(xRealIp.trim())) {
                return xRealIp.trim();
            }
        }

        return cleanRemote != null ? cleanRemote : "unknown_ip";
    }

    public static boolean isValidIp(String ip) {
        if (ip == null || ip.isBlank() || ip.length() > 45) return false;
        String trimmed = ip.trim();
        if (IPV4_PATTERN.matcher(trimmed).matches()) {
            return true;
        }
        if (!trimmed.contains(":") || !IPV6_CHAR_PATTERN.matcher(trimmed).matches()) {
            return false;
        }
        try {
            String hostOnly = trimmed.contains("%") ? trimmed.substring(0, trimmed.indexOf('%')) : trimmed;
            return InetAddress.getByName(hostOnly) instanceof Inet6Address;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isTrustedProxyIp(String ip) {
        try {
            String hostOnly = ip.contains("%") ? ip.substring(0, ip.indexOf('%')) : ip;
            InetAddress addr = InetAddress.getByName(hostOnly);
            if (addr.isLoopbackAddress() || addr.isLinkLocalAddress() || addr.isSiteLocalAddress() || addr.isAnyLocalAddress()) {
                return true;
            }
            byte[] raw = addr.getAddress();
            if (raw.length == 4) {
                int b0 = raw[0] & 0xFF;
                int b1 = raw[1] & 0xFF;
                // 100.64.0.0/10 (CGNAT usado por balanceadores internos cloud)
                if (b0 == 100 && (b1 >= 64 && b1 <= 127)) {
                    return true;
                }
            } else if (raw.length == 16) {
                // IPv6 Unique Local fc00::/7
                if ((raw[0] & 0xFE) == 0xFC) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
