package com.bodega.backend.service;

import com.bodega.backend.dto.*;
import com.bodega.backend.entity.Bodega;
import com.bodega.backend.entity.PedidoWeb;
import com.bodega.backend.entity.PedidoWebDetalle;
import com.bodega.backend.entity.Producto;
import com.bodega.backend.entity.Promocion;
import com.bodega.backend.repository.PedidoWebRepository;
import com.bodega.backend.repository.ProductoRepository;
import com.bodega.backend.repository.PromocionRepository;
import com.bodega.backend.util.PromocionComboUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class PedidoWebService {

    private static final Logger log = LoggerFactory.getLogger(PedidoWebService.class);
    private static final tools.jackson.databind.ObjectMapper JSON_MAPPER = new tools.jackson.databind.ObjectMapper();

    private final PedidoWebRepository pedidoWebRepository;
    private final ProductoRepository productoRepository;
    private final NotificacionService notificacionService;
    private final PromocionRepository promocionRepository;

    // Control de revisiones en memoria ultraligero:
    // Evita consultas a PostgreSQL cuando no hay nuevos pedidos (0% DB overhead en sondeo POS)
    private final ConcurrentHashMap<Long, Long> revisionPorBodega = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Long> conteoPendientesPorBodega = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public PedidoWebService(PedidoWebRepository pedidoWebRepository,
                            ProductoRepository productoRepository) {
        this(pedidoWebRepository, productoRepository, null, null);
    }

    public PedidoWebService(PedidoWebRepository pedidoWebRepository,
                            ProductoRepository productoRepository,
                            NotificacionService notificacionService) {
        this(pedidoWebRepository, productoRepository, notificacionService, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public PedidoWebService(PedidoWebRepository pedidoWebRepository,
                            ProductoRepository productoRepository,
                            @org.springframework.beans.factory.annotation.Autowired(required = false) NotificacionService notificacionService,
                            @org.springframework.beans.factory.annotation.Autowired(required = false) PromocionRepository promocionRepository) {
        this.pedidoWebRepository = pedidoWebRepository;
        this.productoRepository = productoRepository;
        this.notificacionService = notificacionService;
        this.promocionRepository = promocionRepository;
    }

    /**
     * Consulta ultrarrápida en memoria (< 1ms). Si no hay cambios respecto a la última
     * revisión enviada por la caja, responde de inmediato sin tocar PostgreSQL.
     */
    @Transactional(readOnly = true)
    public RevisionPedidosDTO verificarRevision(Long idBodega, Long ultimaRevision) {
        if (idBodega == null) {
            return new RevisionPedidosDTO(false, 0L, 0L, System.currentTimeMillis());
        }

        Long currentRev = revisionPorBodega.getOrDefault(idBodega, 0L);
        Long conteo = conteoPendientesPorBodega.computeIfAbsent(idBodega, k ->
                pedidoWebRepository.countByBodegaIdBodegaAndEstado(k, "PENDIENTE")
        );

        boolean hayCambio = (ultimaRevision == null) || (currentRev > ultimaRevision);

        return RevisionPedidosDTO.builder()
                .hayCambio(hayCambio)
                .revision(currentRev)
                .conteoPendientes(conteo)
                .timestamp(System.currentTimeMillis())
                .build();
    }

    /**
     * Registra un pedido web proveniente del catálogo digital público de la bodega.
     */
    @Transactional
    public PedidoWebDTO registrarPedidoWebPublico(Bodega bodega, PedidoWebCreacionDTO dto) {
        if (bodega == null) {
            throw new IllegalArgumentException("Bodega no especificada");
        }
        if (dto == null || dto.getItems() == null || dto.getItems().isEmpty()) {
            throw new IllegalArgumentException("El pedido web debe incluir al menos un producto.");
        }
        if (dto.getItems().size() > 100) {
            throw new IllegalArgumentException("El pedido web no puede exceder los 100 ítems.");
        }

        String codigo = dto.getCodigoPedido();
        if (codigo == null || codigo.isBlank()) {
            codigo = dto.getIdPedido();
        }
        if (codigo == null || codigo.isBlank() || !codigo.trim().matches("^[#A-Za-z0-9_-]{3,20}$")) {
            int numRandom = 1000 + random.nextInt(9000);
            codigo = "#W-" + numRandom;
        } else {
            codigo = codigo.trim();
        }

        String cliente = dto.getNombreCliente();
        if (cliente == null || cliente.isBlank()) {
            cliente = "Cliente Web";
        }

        PedidoWeb pedido = PedidoWeb.builder()
                .bodega(bodega)
                .codigoPedido(codigo)
                .nombreCliente(cliente.trim())
                .telefonoCliente(dto.getTelefonoCliente() != null ? dto.getTelefonoCliente().trim() : null)
                .notas(dto.getNotas() != null ? dto.getNotas().trim() : null)
                .total(BigDecimal.ZERO)
                .ahorroPromociones(BigDecimal.ZERO)
                .incluyeRetornables(dto.getIncluyeRetornables() != null && dto.getIncluyeRetornables())
                .estado("PENDIENTE")
                .detalles(new ArrayList<>())
                .build();

        Set<Long> productIds = dto.getItems().stream()
                .map(PedidoWebDetalleCreacionDTO::getIdProducto)
                .filter(id -> id != null && id > 0)
                .collect(Collectors.toSet());
        Map<Long, Producto> productosPorId = new HashMap<>();
        if (!productIds.isEmpty()) {
            for (Producto p : productoRepository.findAllById(productIds)) {
                if (p != null && p.getIdProducto() != null
                        && (p.getBodega() == null || bodega.getIdBodega().equals(p.getBodega().getIdBodega()))) {
                    productosPorId.put(p.getIdProducto(), p);
                }
            }
        }

        BigDecimal totalRecalculado = BigDecimal.ZERO;
        Map<Long, Integer> cantidadesEnteras = new HashMap<>();
        for (PedidoWebDetalleCreacionDTO itemDto : dto.getItems()) {
            BigDecimal cantidad = itemDto.getCantidad() != null ? itemDto.getCantidad() : BigDecimal.ONE;
            if (cantidad.compareTo(BigDecimal.ZERO) <= 0 || cantidad.compareTo(new BigDecimal("1000")) > 0) {
                throw new IllegalArgumentException("Cada ítem del pedido debe tener una cantidad válida mayor a 0.");
            }
            cantidad = cantidad.setScale(3, java.math.RoundingMode.HALF_UP);

            Producto prod = null;
            BigDecimal precioUnitarioServidor;
            String nombreFinal = itemDto.getNombreFinal();

            if (itemDto.getIdProducto() != null && itemDto.getIdProducto() > 0) {
                prod = productosPorId.get(itemDto.getIdProducto());
                if (prod == null) {
                    throw new IllegalArgumentException("Producto no disponible en esta tienda (ID: " + itemDto.getIdProducto() + ").");
                }
                if (Boolean.FALSE.equals(prod.getEstado())) {
                    throw new IllegalArgumentException("El producto '" + prod.getNombre() + "' no está disponible actualmente.");
                }
                if (prod.getStockActual() != null && prod.getStockActual().compareTo(cantidad) < 0) {
                    throw new IllegalArgumentException("Stock insuficiente para '" + prod.getNombre() + "'. Disponible: " + prod.getStockActual());
                }
                precioUnitarioServidor = prod.getPrecioVenta() != null
                        ? prod.getPrecioVenta().setScale(2, java.math.RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;
                if (nombreFinal == null || nombreFinal.isBlank()) {
                    nombreFinal = prod.getNombre();
                }
            } else {
                // Ítem sin producto (ej. garantía de envase retornable): validar monto positivo acotado
                BigDecimal precioCliente = itemDto.getPrecioUnitario() != null ? itemDto.getPrecioUnitario() : BigDecimal.ZERO;
                if (precioCliente.compareTo(BigDecimal.ZERO) <= 0 || precioCliente.compareTo(new BigDecimal("500.00")) > 0) {
                    throw new IllegalArgumentException("Cada ítem del pedido debe referenciar un producto válido del catálogo.");
                }
                precioUnitarioServidor = precioCliente.setScale(2, java.math.RoundingMode.HALF_UP);
            }

            BigDecimal subtotalServidor = precioUnitarioServidor.multiply(cantidad).setScale(2, java.math.RoundingMode.HALF_UP);
            totalRecalculado = totalRecalculado.add(subtotalServidor);

            if (prod != null && prod.getIdProducto() != null) {
                int cantEnt = cantidad.intValue();
                if (cantEnt > 0) {
                    cantidadesEnteras.merge(prod.getIdProducto(), cantEnt, Integer::sum);
                }
            }

            PedidoWebDetalle det = PedidoWebDetalle.builder()
                    .producto(prod)
                    .nombreProducto(nombreFinal)
                    .cantidad(cantidad)
                    .precioUnitario(precioUnitarioServidor)
                    .subtotal(subtotalServidor)
                    .badge(itemDto.getBadge() != null ? itemDto.getBadge().trim() : null)
                    .build();

            pedido.agregarDetalle(det);
        }

        // Validar ahorro de promociones en el servidor: los combos exigen ambos productos emparejados
        BigDecimal ahorroAplicado = BigDecimal.ZERO;
        if (dto.getAhorroPromociones() != null && dto.getAhorroPromociones().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal ahorroSolicitado = dto.getAhorroPromociones().setScale(2, java.math.RoundingMode.HALF_UP);
            if (promocionRepository != null && bodega.getIdBodega() != null) {
                java.time.LocalDate hoy = java.time.LocalDate.now();
                List<Promocion> promocionesActivas = promocionRepository
                        .findByBodega_IdBodegaAndActivoTrue(bodega.getIdBodega())
                        .stream()
                        .filter(pr -> {
                            if (pr.getFechaInicio() != null && hoy.isBefore(pr.getFechaInicio())) return false;
                            if (pr.getFechaFin() != null && hoy.isAfter(pr.getFechaFin())) return false;
                            return true;
                        })
                        .collect(Collectors.toList());
                BigDecimal ahorroMaximoServidor = PromocionComboUtil.calcularAhorroMaximoPedido(
                        productosPorId, cantidadesEnteras, promocionesActivas
                );
                ahorroAplicado = ahorroSolicitado.min(ahorroMaximoServidor).min(totalRecalculado);
            } else {
                BigDecimal maxAhorro = totalRecalculado.multiply(new BigDecimal("0.60"))
                        .setScale(2, java.math.RoundingMode.HALF_UP);
                ahorroAplicado = ahorroSolicitado.min(maxAhorro);
            }
        }
        pedido.setAhorroPromociones(ahorroAplicado);
        pedido.setTotal(totalRecalculado.subtract(ahorroAplicado).max(BigDecimal.ZERO).setScale(2, java.math.RoundingMode.HALF_UP));

        PedidoWeb guardado = pedidoWebRepository.save(pedido);

        // Notificar cambio en memoria para despertar inmediatamente a los POS conectados
        Long idBodega = bodega.getIdBodega();
        revisionPorBodega.compute(idBodega, (k, v) -> v == null ? 1L : v + 1L);
        conteoPendientesPorBodega.compute(idBodega, (k, v) -> v == null ? 1L : v + 1L);

        // Disparar notificación SSE en tiempo real a administradores y cajeros con JSON seguro
        if (notificacionService != null) {
            try {
                String meta = JSON_MAPPER.writeValueAsString(Map.of(
                        "idPedidoWeb", guardado.getIdPedidoWeb(),
                        "codigoPedido", guardado.getCodigoPedido() != null ? guardado.getCodigoPedido() : "",
                        "total", guardado.getTotal() != null ? guardado.getTotal() : BigDecimal.ZERO,
                        "cliente", guardado.getNombreCliente() != null ? guardado.getNombreCliente() : "Cliente"
                ));

                notificacionService.crearYNotificar(
                        bodega,
                        null,
                        "TODOS",
                        "NUEVO_PEDIDO_WEB",
                        "¡Nuevo Pedido Web " + guardado.getCodigoPedido() + "!",
                        "Cliente: " + guardado.getNombreCliente() + " • Total: S/ " + guardado.getTotal(),
                        meta,
                        "ALTA"
                );
            } catch (Exception notifEx) {
                log.error("[PedidoWeb] Error emitiendo notificación SSE: {}", notifEx.getMessage());
            }
        }

        log.info("Pedido web registrado exitosamente [id={}, codigo={}, bodega={}]",
                guardado.getIdPedidoWeb(), guardado.getCodigoPedido(), idBodega);

        return toDTO(guardado);
    }

    /**
     * Lista los pedidos web de la bodega ordenados por fecha descendente.
     */
    @Transactional(readOnly = true)
    public List<PedidoWebDTO> listarPedidos(Long idBodega, String estado, int limite) {
        int limitSeguro = Math.max(1, Math.min(limite, 100));
        PageRequest pageRequest = PageRequest.of(0, limitSeguro);

        List<PedidoWeb> lista;
        if (estado != null && !estado.isBlank() && !"TODOS".equalsIgnoreCase(estado)) {
            lista = pedidoWebRepository.findByBodegaIdBodegaAndEstadoOrderByFechaCreacionDesc(
                    idBodega, estado.toUpperCase(Locale.ROOT), pageRequest
            );
        } else {
            lista = pedidoWebRepository.findByBodegaIdBodegaOrderByFechaCreacionDesc(
                    idBodega, pageRequest
            );
        }

        return lista.stream().map(this::toDTO).collect(Collectors.toList());
    }

    /**
     * Actualiza el estado de un pedido (ej. PENDIENTE -> CARGADO_EN_POS -> COMPLETADO).
     */
    @Transactional
    public PedidoWebDTO actualizarEstado(Long idBodega, Long idPedidoWeb, String nuevoEstado) {
        PedidoWeb pedido = pedidoWebRepository.findByIdPedidoWebAndBodegaIdBodega(idPedidoWeb, idBodega)
                .orElseThrow(() -> new IllegalArgumentException("Pedido web no encontrado para esta bodega"));

        String estadoAntiguo = pedido.getEstado();
        String estadoLimpio = nuevoEstado != null ? nuevoEstado.toUpperCase(Locale.ROOT).trim() : "CARGADO_EN_POS";
        if (!Set.of("PENDIENTE", "CARGADO_EN_POS", "COMPLETADO", "CANCELADO").contains(estadoLimpio)) {
            throw new IllegalArgumentException("Estado de pedido inválido: " + estadoLimpio);
        }

        pedido.setEstado(estadoLimpio);
        pedido.setFechaActualizacion(OffsetDateTime.now());
        PedidoWeb actualizado = pedidoWebRepository.save(pedido);

        // Ajustar conteo de pendientes en memoria si cambió el estado
        if ("PENDIENTE".equalsIgnoreCase(estadoAntiguo) && !"PENDIENTE".equalsIgnoreCase(estadoLimpio)) {
            conteoPendientesPorBodega.compute(idBodega, (k, v) -> (v == null || v <= 1L) ? 0L : v - 1L);
        } else if (!"PENDIENTE".equalsIgnoreCase(estadoAntiguo) && "PENDIENTE".equalsIgnoreCase(estadoLimpio)) {
            conteoPendientesPorBodega.compute(idBodega, (k, v) -> v == null ? 1L : v + 1L);
        }

        // Incrementar revisión en memoria
        revisionPorBodega.compute(idBodega, (k, v) -> v == null ? 1L : v + 1L);

        return toDTO(actualizado);
    }

    /**
     * Búsqueda por código de pedido (#W-XXXX), nombre de cliente o teléfono.
     */
    @Transactional(readOnly = true)
    public List<PedidoWebDTO> buscarPedidos(Long idBodega, String query, int limite) {
        if (query == null || query.isBlank()) {
            return listarPedidos(idBodega, null, limite);
        }
        int limitSeguro = Math.max(1, Math.min(limite, 50));
        return pedidoWebRepository.buscarPorFiltro(idBodega, query.trim(), PageRequest.of(0, limitSeguro))
                .stream().map(this::toDTO).collect(Collectors.toList());
    }

    /**
     * Elimina un pedido web.
     */
    @Transactional
    public void eliminarPedido(Long idBodega, Long idPedidoWeb) {
        PedidoWeb pedido = pedidoWebRepository.findByIdPedidoWebAndBodegaIdBodega(idPedidoWeb, idBodega)
                .orElseThrow(() -> new IllegalArgumentException("Pedido web no encontrado para esta bodega"));

        if ("PENDIENTE".equalsIgnoreCase(pedido.getEstado())) {
            conteoPendientesPorBodega.compute(idBodega, (k, v) -> (v == null || v <= 1L) ? 0L : v - 1L);
        }

        pedidoWebRepository.delete(pedido);
        revisionPorBodega.compute(idBodega, (k, v) -> v == null ? 1L : v + 1L);
    }

    public PedidoWebDTO toDTO(PedidoWeb p) {
        if (p == null) return null;

        List<PedidoWebDetalleDTO> items = new ArrayList<>();
        if (p.getDetalles() != null) {
            for (PedidoWebDetalle d : p.getDetalles()) {
                items.add(PedidoWebDetalleDTO.builder()
                        .idDetallePedidoWeb(d.getIdDetallePedidoWeb())
                        .idProducto(d.getProducto() != null ? d.getProducto().getIdProducto() : null)
                        .nombre(d.getNombreProducto())
                        .cantidad(d.getCantidad())
                        .precioUnitario(d.getPrecioUnitario())
                        .subtotal(d.getSubtotal())
                        .badge(d.getBadge())
                        .build());
            }
        }

        return PedidoWebDTO.builder()
                .idPedidoWeb(p.getIdPedidoWeb())
                .idPedido(p.getCodigoPedido())
                .codigoPedido(p.getCodigoPedido())
                .fecha(p.getFechaCreacion())
                .nombreCliente(p.getNombreCliente())
                .telefonoCliente(p.getTelefonoCliente())
                .notas(p.getNotas())
                .total(p.getTotal())
                .ahorroPromociones(p.getAhorroPromociones())
                .incluyeRetornables(p.getIncluyeRetornables())
                .estado(p.getEstado())
                .items(items)
                .build();
    }
}
