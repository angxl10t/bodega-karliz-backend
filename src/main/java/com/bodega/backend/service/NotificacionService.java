package com.bodega.backend.service;

import com.bodega.backend.dto.NotificacionDTO;
import com.bodega.backend.entity.Bodega;
import com.bodega.backend.entity.Notificacion;
import com.bodega.backend.entity.Usuario;
import com.bodega.backend.repository.NotificacionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
public class NotificacionService {

    private static final Logger log = LoggerFactory.getLogger(NotificacionService.class);
    private static final Long SSE_TIMEOUT_MS = 30 * 60 * 1000L; // 30 minutos
    private static final int MAX_SUSCRIPTORES_POR_BODEGA = 15;
    private static final int MAX_SUSCRIPTORES_GLOBAL = 250;

    private final NotificacionRepository notificacionRepository;
    private final Map<Long, CopyOnWriteArrayList<SseSubscriber>> suscriptoresPorBodega = new ConcurrentHashMap<>();
    private final ExecutorService sseDispatchExecutor = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "cajaya-sse-dispatch");
        t.setDaemon(true);
        return t;
    });

    public NotificacionService(NotificacionRepository notificacionRepository) {
        this.notificacionRepository = notificacionRepository;
    }

    public static class SseSubscriber {
        final Long idBodega;
        final Long idUsuario;
        final String rol;
        final SseEmitter emitter;

        public SseSubscriber(Long idBodega, Long idUsuario, String rol, SseEmitter emitter) {
            this.idBodega = idBodega;
            this.idUsuario = idUsuario;
            this.rol = (rol != null) ? rol.trim().toUpperCase() : "CAJERO";
            this.emitter = emitter;
        }

        public boolean coincideDestinatario(Long targetUsuarioId, String targetRol) {
            boolean coincideUsuario = (targetUsuarioId == null) || Objects.equals(this.idUsuario, targetUsuarioId);
            boolean coincideRol = (targetRol == null)
                    || "TODOS".equalsIgnoreCase(targetRol)
                    || this.rol.equalsIgnoreCase(targetRol)
                    || ("ADMIN".equalsIgnoreCase(targetRol) && "SUPERADMIN".equalsIgnoreCase(this.rol));
            return coincideUsuario && coincideRol;
        }
    }

    private long totalSuscriptoresGlobales() {
        return suscriptoresPorBodega.values().stream().mapToLong(List::size).sum();
    }

    private void removerYSellar(SseSubscriber sub, Exception cause) {
        if (sub == null) return;
        CopyOnWriteArrayList<SseSubscriber> lista = suscriptoresPorBodega.get(sub.idBodega);
        if (lista != null) {
            lista.remove(sub);
            if (lista.isEmpty()) {
                suscriptoresPorBodega.remove(sub.idBodega, lista);
            }
        }
        try {
            if (cause != null) {
                sub.emitter.completeWithError(cause);
            } else {
                sub.emitter.complete();
            }
        } catch (Exception ignored) {}
    }

    /**
     * Suscribe un cliente HTTP vía Server-Sent Events (SSE).
     * Aisla cuotas por bodega para impedir desalojos cross-tenant.
     */
    public SseEmitter suscribir(Long idBodega, Long idUsuario, String rol) {
        if (idBodega == null) {
            throw new IllegalArgumentException("idBodega es requerido para la suscripción SSE");
        }

        CopyOnWriteArrayList<SseSubscriber> listaBodega = suscriptoresPorBodega
                .computeIfAbsent(idBodega, k -> new CopyOnWriteArrayList<>());

        // Protección por Bodega (sin afectar otros tenants)
        if (listaBodega.size() >= MAX_SUSCRIPTORES_POR_BODEGA) {
            SseSubscriber viejo = listaBodega.stream()
                    .filter(s -> idUsuario == null || Objects.equals(s.idUsuario, idUsuario))
                    .findFirst()
                    .orElse(listaBodega.isEmpty() ? null : listaBodega.get(0));
            if (viejo != null) {
                removerYSellar(viejo, null);
            }
        }

        // Protección global contra saturación total del contenedor
        if (totalSuscriptoresGlobales() >= MAX_SUSCRIPTORES_GLOBAL && !listaBodega.isEmpty()) {
            removerYSellar(listaBodega.get(0), null);
        }

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        SseSubscriber subscriber = new SseSubscriber(idBodega, idUsuario, rol, emitter);
        listaBodega.add(subscriber);

        Runnable cleanup = () -> {
            listaBodega.remove(subscriber);
            if (listaBodega.isEmpty()) {
                suscriptoresPorBodega.remove(idBodega, listaBodega);
            }
        };

        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> removerYSellar(subscriber, null));
        emitter.onError(e -> cleanup.run());

        // Enviar evento inicial de conexión con conteo de no leídas
        try {
            long noLeidas = notificacionRepository.contarNoLeidas(idBodega, idUsuario, subscriber.rol);
            emitter.send(SseEmitter.event()
                    .name("INIT")
                    .data(Map.of(
                            "status", "CONNECTED",
                            "noLeidas", noLeidas,
                            "timestamp", System.currentTimeMillis()
                    )));
        } catch (Exception e) {
            removerYSellar(subscriber, e);
        }

        log.info("[SSE] Nuevo suscriptor conectado [bodega={}, usuario={}, rol={}] Total activos: {}",
                idBodega, idUsuario, rol, totalSuscriptoresGlobales());

        return emitter;
    }

    /**
     * Heartbeat periódico cada 25 segundos para evitar que proxies y Render cierren conexiones inactivas.
     */
    @Scheduled(fixedRate = 25000)
    public void enviarHeartbeat() {
        if (suscriptoresPorBodega.isEmpty()) return;

        for (CopyOnWriteArrayList<SseSubscriber> lista : suscriptoresPorBodega.values()) {
            for (SseSubscriber sub : lista) {
                try {
                    sub.emitter.send(SseEmitter.event().comment("ping"));
                } catch (Exception e) {
                    removerYSellar(sub, e);
                }
            }
        }
    }

    /**
     * Guarda la notificación en base de datos dentro de la transacción y despacha vía SSE
     * DESPUÉS del commit (post-commit) de forma asíncrona para no retener conexiones HikariCP durante I/O de red.
     */
    @Transactional
    public NotificacionDTO crearYNotificar(Bodega bodega,
                                          Usuario usuarioDestinatario,
                                          String rolDestinatario,
                                          String tipo,
                                          String titulo,
                                          String mensaje,
                                          String metadataJson,
                                          String prioridad) {
        if (bodega == null) {
            throw new IllegalArgumentException("Bodega es obligatoria para emitir notificaciones");
        }

        String rolFinal = (rolDestinatario != null && !rolDestinatario.isBlank())
                ? rolDestinatario.trim().toUpperCase()
                : "TODOS";

        Notificacion notif = Notificacion.builder()
                .bodega(bodega)
                .usuarioDestinatario(usuarioDestinatario)
                .rolDestinatario(rolFinal)
                .tipo(tipo.trim().toUpperCase())
                .titulo(titulo.trim())
                .mensaje(mensaje.trim())
                .metadataJson(metadataJson)
                .prioridad((prioridad != null && !prioridad.isBlank()) ? prioridad.trim().toUpperCase() : "MEDIA")
                .leido(false)
                .build();

        Notificacion guardada = notificacionRepository.save(notif);
        NotificacionDTO dto = toDTO(guardada);

        Long idBodega = bodega.getIdBodega();
        Long idTargetUsuario = (usuarioDestinatario != null) ? usuarioDestinatario.getIdUsuario() : null;

        Runnable dispatchTask = () -> emitirSseAInquilino(idBodega, idTargetUsuario, rolFinal, dto);

        if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            sseDispatchExecutor.execute(dispatchTask);
                        }
                    });
        } else {
            dispatchTask.run();
        }

        return dto;
    }

    private void emitirSseAInquilino(Long idBodega, Long idTargetUsuario, String rolFinal, NotificacionDTO dto) {
        CopyOnWriteArrayList<SseSubscriber> lista = suscriptoresPorBodega.get(idBodega);
        if (lista == null || lista.isEmpty()) return;

        int enviados = 0;
        for (SseSubscriber sub : lista) {
            if (sub.coincideDestinatario(idTargetUsuario, rolFinal)) {
                try {
                    sub.emitter.send(SseEmitter.event()
                            .name("notificacion")
                            .id(String.valueOf(dto.getIdNotificacion()))
                            .data(dto));
                    enviados++;
                } catch (Exception e) {
                    removerYSellar(sub, e);
                }
            }
        }
        log.info("[Notificaciones] Notificación emitida [tipo={}, bodega={}, rol={}] despachada a {} clientes",
                dto.getTipo(), idBodega, rolFinal, enviados);
    }

    @Transactional(readOnly = true)
    public List<NotificacionDTO> listar(Long idBodega, Long idUsuario, String rol, int limite) {
        int limitSeguro = Math.max(1, Math.min(limite, 100));
        String rolNorm = (rol != null) ? rol.trim().toUpperCase() : "CAJERO";
        return notificacionRepository.listarPorBodegaYDestinatario(idBodega, idUsuario, rolNorm, PageRequest.of(0, limitSeguro))
                .stream()
                .map(this::toDTO)
                .toList();
    }

    @Transactional(readOnly = true)
    public long contarNoLeidas(Long idBodega, Long idUsuario, String rol) {
        String rolNorm = (rol != null) ? rol.trim().toUpperCase() : "CAJERO";
        return notificacionRepository.contarNoLeidas(idBodega, idUsuario, rolNorm);
    }

    @Transactional(readOnly = true)
    public boolean existeAlertaStockPendiente(Long idBodega, Long idProducto, boolean agotado) {
        if (idBodega == null || idProducto == null) return false;
        String prodFilter = "\"idProducto\":" + idProducto + ",";
        String tituloLike = agotado ? "%Agotado%" : null;
        return notificacionRepository.existeAlertaStockPendiente(idBodega, prodFilter, tituloLike);
    }

    @Transactional
    public boolean marcarComoLeida(Long idBodega, Long idUsuario, String rol, Long idNotificacion) {
        Optional<Notificacion> opt = notificacionRepository.findById(idNotificacion);
        if (opt.isPresent()) {
            Notificacion n = opt.get();
            if (Objects.equals(n.getBodega().getIdBodega(), idBodega)) {
                String rolNorm = (rol != null) ? rol.trim().toUpperCase() : "CAJERO";
                boolean esAdmin = "ADMIN".equalsIgnoreCase(rolNorm) || "SUPERADMIN".equalsIgnoreCase(rolNorm);
                boolean esDestinatarioUsuario = n.getUsuarioDestinatario() == null
                        || (idUsuario != null && Objects.equals(n.getUsuarioDestinatario().getIdUsuario(), idUsuario));
                boolean esDestinatarioRol = "TODOS".equalsIgnoreCase(n.getRolDestinatario())
                        || n.getRolDestinatario() == null
                        || n.getRolDestinatario().equalsIgnoreCase(rolNorm);

                if (esAdmin || (esDestinatarioUsuario && esDestinatarioRol)) {
                    n.setLeido(true);
                    n.setFechaLeido(OffsetDateTime.now());
                    notificacionRepository.save(n);
                    return true;
                }
            }
        }
        return false;
    }

    @Transactional
    public int marcarTodasComoLeidas(Long idBodega, Long idUsuario, String rol) {
        String rolNorm = (rol != null) ? rol.trim().toUpperCase() : "CAJERO";
        return notificacionRepository.marcarTodasComoLeidas(idBodega, idUsuario, rolNorm, OffsetDateTime.now());
    }

    public NotificacionDTO toDTO(Notificacion n) {
        return NotificacionDTO.builder()
                .idNotificacion(n.getIdNotificacion())
                .idBodega(n.getBodega().getIdBodega())
                .idUsuarioDestinatario(n.getUsuarioDestinatario() != null ? n.getUsuarioDestinatario().getIdUsuario() : null)
                .rolDestinatario(n.getRolDestinatario())
                .tipo(n.getTipo())
                .titulo(n.getTitulo())
                .mensaje(n.getMensaje())
                .metadataJson(n.getMetadataJson())
                .prioridad(n.getPrioridad())
                .leido(n.getLeido())
                .fechaCreacion(n.getFechaCreacion())
                .fechaLeido(n.getFechaLeido())
                .build();
    }
}
