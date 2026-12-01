package com.bodega.backend.service;

import com.bodega.backend.dto.WebhookYapeDTO;
import com.bodega.backend.entity.YapeTransaccionRecibida;
import com.bodega.backend.repository.YapeTransaccionRecibidaRepository;
import com.bodega.backend.security.EnvironmentSecurityHelper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class YapeWebhookService {

    private static final Logger log = LoggerFactory.getLogger(YapeWebhookService.class);

    public static final String DEFAULT_DEV_SECRET = "CajayaYapeSecretKey2026Secure";

    // Patrones regex para parsing resiliente de notificaciones oficiales de Yape y Plin (incluye comas de miles)
    private static final Pattern PATTERN_MONTO = Pattern.compile("(?:S/\\.?|S/|PEN|monto:?\\s*S/?)\\s*([0-9]{1,3}(?:,[0-9]{3})*(?:\\.[0-9]{1,2})?|[0-9]+(?:\\.[0-9]{1,2})?)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PATTERN_COD_OP = Pattern.compile("(?:operaci[oó]n|op|nro|c[oó]digo|cod|ref)[\\s.:#]*([0-9]{4,15})", Pattern.CASE_INSENSITIVE);
    private static final Pattern PATTERN_REMITENTE = Pattern.compile("de\\s+([A-Za-zÁÉÍÓÚñáéíóú\\s]{3,35})(?:\\.|\\s+Nro|\\s+Op|\\s+operaci|\\s+por|\\s+con|$)", Pattern.CASE_INSENSITIVE);

    private final YapeTransaccionRecibidaRepository yapeTransaccionRecibidaRepository;

    @Value("${cajaya.yape.webhook-secret:" + DEFAULT_DEV_SECRET + "}")
    private String configuredSecret;

    @Value("${spring.profiles.active:default}")
    private String activeProfile = "default";

    public YapeWebhookService(YapeTransaccionRecibidaRepository yapeTransaccionRecibidaRepository) {
        this.yapeTransaccionRecibidaRepository = yapeTransaccionRecibidaRepository;
    }

    @PostConstruct
    public void validateSecret() {
        String trimmedSecret = configuredSecret != null ? configuredSecret.trim() : "";
        if (trimmedSecret.length() < 16) {
            throw new IllegalStateException(
                    "CRITICAL SECURITY CONFIGURATION ERROR: La variable de entorno YAPE_WEBHOOK_SECRET no está configurada o tiene menos de 16 caracteres."
            );
        }

        boolean isProduction = EnvironmentSecurityHelper.isProduction(activeProfile);
        if (isProduction && DEFAULT_DEV_SECRET.equals(trimmedSecret)) {
            throw new IllegalStateException(
                    "CRITICAL SECURITY CONFIGURATION ERROR: Se detectó el uso de YAPE_WEBHOOK_SECRET por defecto en entorno de producción. " +
                    "Configura una clave única en Render (YAPE_WEBHOOK_SECRET) y actualízala en el cliente MacroDroid."
            );
        } else if (DEFAULT_DEV_SECRET.equals(trimmedSecret)) {
            log.warn(
                    "[SECURITY ADVISORY] YapeWebhookService está ejecutándose con el secreto por defecto de desarrollo. " +
                    "Configure YAPE_WEBHOOK_SECRET antes de desplegar en producción."
            );
        }
    }

    @Transactional
    public YapeTransaccionRecibida procesarNotificacionYape(String secretHeader, WebhookYapeDTO dto) {
        // Blindaje contra ataques de tiempo (Timing Attack) y validación de autenticidad en tiempo constante
        if (secretHeader == null || secretHeader.isBlank() || configuredSecret == null || configuredSecret.isBlank()) {
            log.warn("[YapeWebhook] Intento de acceso no autorizado con secret ausente.");
            throw new org.springframework.security.access.AccessDeniedException("Acceso no autorizado: Token secreto X-Yape-Secret inválido o ausente.");
        }

        byte[] provided = secretHeader.trim().getBytes(StandardCharsets.UTF_8);
        byte[] expected = configuredSecret.trim().getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(provided, expected)) {
            log.warn("[YapeWebhook] Intento de acceso no autorizado con secret incorrecto.");
            throw new org.springframework.security.access.AccessDeniedException("Acceso no autorizado: Token secreto X-Yape-Secret inválido o ausente.");
        }

        String raw = dto.getTextoNotificacion() != null ? dto.getTextoNotificacion().trim() : "";
        if (raw.length() > 1000) raw = raw.substring(0, 1000);
        String codOp = dto.getCodigoOperacion() != null ? dto.getCodigoOperacion().trim().toUpperCase(java.util.Locale.ROOT) : null;
        BigDecimal monto = dto.getMonto();
        String billetera = dto.getBilletera() != null ? dto.getBilletera().toUpperCase().trim() : "";
        String remitente = dto.getNombreRemitente() != null ? dto.getNombreRemitente().trim() : null;

        // Si faltan datos estructurados pero vino el texto de la notificación push, parsear con regex
        if ((codOp == null || codOp.isBlank()) && !raw.isBlank()) {
            Matcher mOp = PATTERN_COD_OP.matcher(raw);
            if (mOp.find()) {
                codOp = mOp.group(1).trim().toUpperCase(java.util.Locale.ROOT);
            }
        }

        if (monto == null && !raw.isBlank()) {
            Matcher mMonto = PATTERN_MONTO.matcher(raw);
            if (mMonto.find()) {
                try {
                    monto = new BigDecimal(mMonto.group(1).trim().replace(",", ""));
                } catch (Exception ignored) {}
            }
        }

        if (billetera.isBlank()) {
            billetera = raw.toLowerCase().contains("plin") ? "PLIN" : "YAPE";
        }

        if ((remitente == null || remitente.isBlank()) && !raw.isBlank()) {
            Matcher mRem = PATTERN_REMITENTE.matcher(raw);
            if (mRem.find()) {
                remitente = mRem.group(1).trim();
            }
        }

        if (codOp == null || codOp.isBlank()) {
            throw new IllegalArgumentException("No se pudo identificar el código de operación en la notificación recibida.");
        }
        if (codOp.length() > 50) codOp = codOp.substring(0, 50);
        if (billetera.length() > 20) billetera = billetera.substring(0, 20);
        if (remitente != null && remitente.length() > 120) remitente = remitente.substring(0, 120);

        if (monto == null || monto.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("No se pudo identificar un monto válido en la notificación recibida.");
        }
        monto = monto.setScale(2, java.math.RoundingMode.HALF_UP);

        // Idempotencia: Si ya se recibió antes esta misma notificación, retornar la existente sin duplicar
        var existenteOpt = yapeTransaccionRecibidaRepository.findFirstByCodigoOperacion(codOp);
        if (existenteOpt.isPresent()) {
            log.info("[YapeWebhook] Notificación de operación {} ya registrada previamente. Idempotente.", codOp);
            return existenteOpt.get();
        }

        YapeTransaccionRecibida tx = new YapeTransaccionRecibida();
        tx.setCodigoOperacion(codOp);
        tx.setMonto(monto);
        tx.setBilletera(billetera);
        tx.setNombreRemitente(remitente);
        tx.setTextoNotificacion(raw);
        tx.setUsado(false);

        try {
            YapeTransaccionRecibida guardada = yapeTransaccionRecibidaRepository.save(tx);
            log.info("[YapeWebhook] Nueva transacción {} registrada exitosamente. Op: {}, Monto: S/ {}, Remitente: {}", 
                    billetera, codOp, monto, remitente);
            return guardada;
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            return yapeTransaccionRecibidaRepository.findFirstByCodigoOperacion(codOp)
                    .orElseThrow(() -> ex);
        }
    }

    @Transactional(readOnly = true)
    public List<YapeTransaccionRecibida> listarTodas() {
        return yapeTransaccionRecibidaRepository.findTop200ByOrderByFechaRecepcionDesc();
    }
}
