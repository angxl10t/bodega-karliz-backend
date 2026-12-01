package com.bodega.backend.controller;

import com.bodega.backend.dto.ProductoDTO;
import com.bodega.backend.service.ProductoService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/productos")
public class ProductoController {

    private final ProductoService productoService;

    public ProductoController(ProductoService productoService) {
        this.productoService = productoService;
    }

    @GetMapping
    public ResponseEntity<List<ProductoDTO>> listarActivos() {
        return ResponseEntity.ok(productoService.listarActivos());
    }

    @GetMapping("/marcas")
    @PreAuthorize("hasAnyRole('ADMIN', 'CAJERO', 'SUPERADMIN')")
    public ResponseEntity<List<Map<String, Object>>> listarMarcas() {
        return ResponseEntity.ok(productoService.listarMarcasConConteo());
    }

    @GetMapping("/siguiente-codigo")
    public ResponseEntity<Map<String, String>> siguienteCodigo(@RequestParam Long idCategoria) {
        String codigo = productoService.generarSiguienteCodigo(idCategoria);
        return ResponseEntity.ok(Map.of("codigo", codigo));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'CAJERO', 'SUPERADMIN')")
    public ResponseEntity<ProductoDTO> obtenerPorId(@PathVariable Long id) {
        return ResponseEntity.ok(productoService.obtenerPorId(id));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERADMIN')")
    public ResponseEntity<ProductoDTO> crear(@Valid @RequestBody ProductoDTO dto) {
        return new ResponseEntity<>(productoService.crear(dto), HttpStatus.CREATED);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERADMIN')")
    public ResponseEntity<ProductoDTO> actualizar(@PathVariable Long id, @Valid @RequestBody ProductoDTO dto) {
        return ResponseEntity.ok(productoService.actualizar(id, dto));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERADMIN')")
    public ResponseEntity<Void> desactivar(@PathVariable Long id) {
        productoService.desactivar(id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(value = "/exportar-csv", produces = "text/csv; charset=UTF-8")
    @PreAuthorize("hasAnyRole('ADMIN', 'SUPERADMIN')")
    public ResponseEntity<byte[]> exportarCsv() {
        byte[] csv = productoService.exportarCsv();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"catalogo_productos.csv\"")
                .header(HttpHeaders.CONTENT_TYPE, "text/csv; charset=UTF-8")
                .body(csv);
    }

    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024; // 5 MB max
    private static final java.util.Set<String> ALLOWED_IMAGE_TYPES = java.util.Set.of(
        "image/jpeg", "image/png", "image/webp", "image/gif", "image/avif"
    );

    /**
     * Cliente HTTP reutilizable (Singleton) para el proxy de imágenes.
     * Mantiene un pool de conexiones TCP persistentes (HTTP Keep-Alive / HTTP/2),
     * previniendo fugas de descriptores de sockets (TIME_WAIT) y saturación de hilos.
     */
    private static final java.net.http.HttpClient IMAGE_PROXY_HTTP_CLIENT = java.net.http.HttpClient.newBuilder()
            .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
            .connectTimeout(java.time.Duration.ofSeconds(4))
            .build();

    /**
     * Validador defensivo anti-SSRF (Server-Side Request Forgery).
     * Bloquea terminantemente consultas a localhost, IPs privadas (RFC 1918),
     * enlace local (APIPA/Cloud Metadata 169.254.169.254) y dominios internos.
     */
    private boolean isSafeAddress(java.net.InetAddress addr) {
        if (addr == null
                || addr.isLoopbackAddress()
                || addr.isAnyLocalAddress()
                || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress()
                || addr.isMulticastAddress()) {
            return false;
        }
        byte[] raw = addr.getAddress();
        if (raw.length == 4) {
            int b0 = raw[0] & 0xFF;
            int b1 = raw[1] & 0xFF;
            if (b0 == 10) return false; // 10.0.0.0/8
            if (b0 == 100 && (b1 >= 64 && b1 <= 127)) return false; // 100.64.0.0/10 (CGNAT)
            if (b0 == 172 && (b1 >= 16 && b1 <= 31)) return false; // 172.16.0.0/12
            if (b0 == 192 && b1 == 168) return false; // 192.168.0.0/16
            if (b0 == 169 && b1 == 254) return false; // 169.254.0.0/16 (Metadata AWS/GCP/Render)
            if (b0 == 127) return false; // 127.0.0.0/8
            if (b0 == 0) return false;
        } else if (raw.length == 16) {
            // IPv6 Unique Local Address (fc00::/7)
            if ((raw[0] & 0xFE) == 0xFC) return false;
            // IPv4-mapped IPv6 (::ffff:0:0/96)
            boolean isIpv4Mapped = true;
            for (int i = 0; i < 10; i++) {
                if (raw[i] != 0) {
                    isIpv4Mapped = false;
                    break;
                }
            }
            if (isIpv4Mapped && (raw[10] & 0xFF) == 0xFF && (raw[11] & 0xFF) == 0xFF) {
                int b0 = raw[12] & 0xFF;
                int b1 = raw[13] & 0xFF;
                if (b0 == 10 || b0 == 127 || b0 == 0
                        || (b0 == 169 && b1 == 254)
                        || (b0 == 172 && b1 >= 16 && b1 <= 31)
                        || (b0 == 192 && b1 == 168)
                        || (b0 == 100 && b1 >= 64 && b1 <= 127)) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean isSafeExternalHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String lowerHost = host.trim().toLowerCase();
        if (lowerHost.equals("localhost") || lowerHost.endsWith(".localhost") ||
            lowerHost.equals("127.0.0.1") || lowerHost.equals("0.0.0.0") ||
            lowerHost.equals("::1") || lowerHost.equals("169.254.169.254") ||
            lowerHost.endsWith(".internal") || lowerHost.endsWith(".local") || lowerHost.endsWith(".lan")) {
            return false;
        }
        try {
            java.net.InetAddress[] addresses = java.net.InetAddress.getAllByName(host);
            if (addresses.length == 0) return false;
            for (java.net.InetAddress addr : addresses) {
                if (!isSafeAddress(addr)) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Proxy seguro de imágenes con defensas anti-SSRF, verificación estricta de Content-Type
     * y lectura en streaming acotada a 5 MB para prevenir saturación de memoria heap (OOM).
     */
    @GetMapping("/proxy-image")
    public ResponseEntity<byte[]> proxyImage(@RequestParam("url") String targetUrl) {
        try {
            if (targetUrl == null || targetUrl.isBlank()) {
                return ResponseEntity.badRequest().build();
            }
            java.net.URI uri = new java.net.URI(targetUrl.trim());
            String scheme = uri.getScheme();
            if (scheme == null || (!scheme.equalsIgnoreCase("http") && !scheme.equalsIgnoreCase("https"))) {
                return ResponseEntity.badRequest().build();
            }
            if (uri.getRawUserInfo() != null) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
            int port = uri.getPort();
            if (port != -1 && port != 80 && port != 443) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }

            String host = uri.getHost();
            if (!isSafeExternalHost(host)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }

            // Doble verificación cercana al envío para mitigar ventana de DNS rebinding
            java.net.InetAddress[] resolved = java.net.InetAddress.getAllByName(host);
            if (resolved.length == 0) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
            }
            for (java.net.InetAddress addr : resolved) {
                if (!isSafeAddress(addr)) {
                    return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
                }
            }

            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder(uri)
                    .header("User-Agent", "CajaYa-POS-ImageProxy/1.4")
                    .timeout(java.time.Duration.ofSeconds(6))
                    .GET()
                    .build();

            java.net.http.HttpResponse<java.io.InputStream> res = IMAGE_PROXY_HTTP_CLIENT.send(
                    req, java.net.http.HttpResponse.BodyHandlers.ofInputStream());

            try (java.io.InputStream bodyStream = res.body()) {
                if (res.statusCode() != 200) {
                    return ResponseEntity.status(res.statusCode()).build();
                }

                String rawContentType = res.headers().firstValue("content-type").orElse("").toLowerCase();
                String baseType = rawContentType.split(";")[0].trim();
                if (!ALLOWED_IMAGE_TYPES.contains(baseType) && !baseType.startsWith("image/")) {
                    return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).build();
                }

                long contentLength = res.headers().firstValueAsLong("content-length").orElse(-1L);
                if (contentLength > MAX_IMAGE_BYTES) {
                    return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
                }

                java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int bytesRead;
                int totalRead = 0;
                while ((bytesRead = bodyStream.read(chunk)) != -1) {
                    totalRead += bytesRead;
                    if (totalRead > MAX_IMAGE_BYTES) {
                        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).build();
                    }
                    buffer.write(chunk, 0, bytesRead);
                }

                return ResponseEntity.ok()
                        .header(HttpHeaders.CONTENT_TYPE, baseType)
                        .header(HttpHeaders.CACHE_CONTROL, "public, max-age=604800, immutable")
                        .header("X-Content-Type-Options", "nosniff")
                        .body(buffer.toByteArray());
            }
        } catch (Exception e) {
            return ResponseEntity.notFound().build();
        }
    }
}
