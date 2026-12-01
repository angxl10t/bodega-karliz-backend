package com.bodega.backend.service;

import com.bodega.backend.dto.CierreCajaDTO;
import com.bodega.backend.dto.VentaDTO;
import com.bodega.backend.dto.VentaDetalleDTO;
import com.bodega.backend.entity.*;
import com.bodega.backend.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class VentaService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(VentaService.class);
    private static final tools.jackson.databind.ObjectMapper JSON_MAPPER = new tools.jackson.databind.ObjectMapper();

    private final VentaRepository ventaRepository;
    private final VentaDetalleRepository ventaDetalleRepository;
    private final ProductoRepository productoRepository;
    private final MovimientoInventarioRepository movimientoInventarioRepository;
    private final TenantService tenantService;
    private final com.bodega.backend.repository.BodegaRepository bodegaRepository;
    private final SunatRestEmissionService sunatRestEmissionService;
    private final ClienteRepository clienteRepository;
    private final AnalyticsService analyticsService;
    private final NotificacionService notificacionService;

    public VentaService(VentaRepository ventaRepository,
                        VentaDetalleRepository ventaDetalleRepository,
                        ProductoRepository productoRepository,
                        MovimientoInventarioRepository movimientoInventarioRepository,
                        TenantService tenantService,
                        com.bodega.backend.repository.BodegaRepository bodegaRepository,
                        SunatRestEmissionService sunatRestEmissionService,
                        ClienteRepository clienteRepository) {
        this(ventaRepository, ventaDetalleRepository, productoRepository, movimientoInventarioRepository,
             tenantService, bodegaRepository, sunatRestEmissionService, clienteRepository, null, null);
    }

    @Autowired
    public VentaService(VentaRepository ventaRepository,
                        VentaDetalleRepository ventaDetalleRepository,
                        ProductoRepository productoRepository,
                        MovimientoInventarioRepository movimientoInventarioRepository,
                        TenantService tenantService,
                        com.bodega.backend.repository.BodegaRepository bodegaRepository,
                        SunatRestEmissionService sunatRestEmissionService,
                        ClienteRepository clienteRepository,
                        @Autowired(required = false) AnalyticsService analyticsService,
                        @Autowired(required = false) NotificacionService notificacionService) {
        this.ventaRepository = ventaRepository;
        this.ventaDetalleRepository = ventaDetalleRepository;
        this.productoRepository = productoRepository;
        this.movimientoInventarioRepository = movimientoInventarioRepository;
        this.tenantService = tenantService;
        this.bodegaRepository = bodegaRepository;
        this.sunatRestEmissionService = sunatRestEmissionService;
        this.clienteRepository = clienteRepository;
        this.analyticsService = analyticsService;
        this.notificacionService = notificacionService;
    }

    @Transactional
    public VentaDTO registrarVenta(VentaDTO dto) {
        Long idBodega = tenantService.getCurrentBodegaId();

        // Idempotencia: Si la transacción ya fue procesada (por reintento de red), retornar la venta existente
        if (dto.getIdempotencyKey() != null && !dto.getIdempotencyKey().isBlank()) {
            String idempKey = dto.getIdempotencyKey().trim();
            java.util.Optional<Venta> ventaExistente = ventaRepository.findByBodega_IdBodegaAndIdempotencyKey(idBodega, idempKey);
            if (ventaExistente.isPresent()) {
                Venta ve = ventaExistente.get();
                List<VentaDetalle> dets = ventaDetalleRepository.findByVenta(ve);
                return mapToDTO(ve, dets);
            }
        }

        // Adquirir bloqueo pesimista sobre Bodega ANTES de cargar entidad en L1 Cache para evitar lecturas obsoletas de correlativos
        java.util.Optional<Bodega> bodegaLockedOpt = bodegaRepository.findByIdForUpdate(idBodega);
        Bodega bodega = bodegaLockedOpt.orElseGet(() -> tenantService.getCurrentBodega());
        Venta venta = new Venta();
        venta.setBodega(bodega);
        if (dto.getIdempotencyKey() != null && !dto.getIdempotencyKey().isBlank()) {
            venta.setIdempotencyKey(dto.getIdempotencyKey().trim());
        }
        String docCliente = sanitizarTextoImpresion(dto.getClienteDocumento(), 20, null);
        String nomCliente = sanitizarTextoImpresion(dto.getClienteNombre(), 150, "Público General");

        boolean esCredito = "Crédito".equalsIgnoreCase(dto.getMetodoPago()) ||
                            "Credito".equalsIgnoreCase(dto.getMetodoPago()) ||
                            "Fiado".equalsIgnoreCase(dto.getMetodoPago());

        Cliente clienteBloqueado = null;
        if (dto.getIdCliente() != null) {
            Cliente c = esCredito
                    ? clienteRepository.findByIdForUpdateAndBodega(dto.getIdCliente(), idBodega)
                            .orElseThrow(() -> new RuntimeException("Cliente no encontrado con ID: " + dto.getIdCliente()))
                    : clienteRepository.findByIdClienteAndBodega_IdBodega(dto.getIdCliente(), idBodega)
                            .orElseThrow(() -> new RuntimeException("Cliente no encontrado con ID: " + dto.getIdCliente()));
            clienteBloqueado = c;
            venta.setCliente(c);
            if (nomCliente == null || "Público General".equals(nomCliente)) {
                nomCliente = c.getNombreCompleto();
            }
            if (docCliente == null && c.getDocumento() != null) {
                docCliente = c.getDocumento();
            }
        }

        venta.setClienteDocumento(docCliente);
        venta.setClienteNombre(nomCliente);
        venta.setMetodoPago(dto.getMetodoPago() != null ? dto.getMetodoPago() : "Efectivo");

        String usuarioActual = obtenerUsuarioActual();
        venta.setUsuarioRegistro(usuarioActual);
        venta.setEstado("COMPLETADA");

        BigDecimal totalVenta = BigDecimal.ZERO;
        List<VentaDetalle> detallesGuardados = new ArrayList<>();

        // Consolidación atómica: fusionar cantidades repetidas del mismo idProducto
        Map<Long, BigDecimal> cantidadesConsolidadas = new LinkedHashMap<>();
        for (VentaDetalleDTO d : dto.getDetalles()) {
            if (d.getIdProducto() == null) {
                throw new RuntimeException("Cada ítem de la venta debe tener un producto válido asignado.");
            }
            if (d.getCantidad() == null || d.getCantidad().compareTo(BigDecimal.ZERO) <= 0) {
                throw new RuntimeException("La cantidad solicitada para cada producto en la venta debe ser mayor a cero.");
            }
            cantidadesConsolidadas.merge(d.getIdProducto(), d.getCantidad(), BigDecimal::add);
        }

        if (cantidadesConsolidadas.isEmpty()) {
            throw new RuntimeException("La venta debe contener al menos un producto con cantidad válida.");
        }

        // Prevención de Deadlock en concurrencia: ordenar siempre por idProducto ascendente
        List<Long> idsProductosOrdenados = new ArrayList<>(cantidadesConsolidadas.keySet());
        Collections.sort(idsProductosOrdenados);

        // Bloqueo pesimista exclusivo en lote ordenado por ID ascendente para evitar N queries y deadlocks
        Map<Long, Producto> productosBloqueados = new HashMap<>();
        for (Producto p : productoRepository.findAllByIdForUpdateAndBodega(idsProductosOrdenados, idBodega)) {
            productosBloqueados.put(p.getIdProducto(), p);
        }

        List<Producto> productosAActualizar = new ArrayList<>(idsProductosOrdenados.size());
        List<MovimientoInventario> movimientosAGuardar = new ArrayList<>(idsProductosOrdenados.size());
        String motivoVenta = "Venta al cliente: " + nomCliente;
        if (motivoVenta.length() > 255) {
            motivoVenta = motivoVenta.substring(0, 255);
        }

        for (Long idProd : idsProductosOrdenados) {
            BigDecimal cantidadTotal = cantidadesConsolidadas.get(idProd).setScale(3, java.math.RoundingMode.HALF_UP);

            Producto producto = productosBloqueados.get(idProd);
            if (producto == null) {
                throw new RuntimeException("Producto no encontrado en esta bodega: " + idProd);
            }

            // Validación de Integridad de Catálogo: No vender productos dados de baja o inactivos
            if (Boolean.FALSE.equals(producto.getEstado())) {
                throw new RuntimeException("No se puede vender el producto dado de baja o inactivo: " + producto.getNombre());
            }

            // Validación estricta y segura de Stock contra la cantidad total solicitada
            BigDecimal stockDisponible = (producto.getStockActual() != null ? producto.getStockActual() : BigDecimal.ZERO);
            if (stockDisponible.compareTo(cantidadTotal) < 0) {
                throw new RuntimeException("Stock insuficiente para: " + producto.getNombre() + 
                                           ". Tienes: " + stockDisponible + " y quieres vender: " + cantidadTotal);
            }

            // Seguridad: El precio se extrae directamente de la base de datos con redondeo comercial exacto
            BigDecimal precioFinal = producto.getPrecioVenta().setScale(2, java.math.RoundingMode.HALF_UP);
            BigDecimal subtotal = cantidadTotal.multiply(precioFinal).setScale(2, java.math.RoundingMode.HALF_UP);
            totalVenta = totalVenta.add(subtotal);

            VentaDetalle detalle = new VentaDetalle();
            detalle.setProducto(producto);
            detalle.setCantidad(cantidadTotal);
            detalle.setPrecioUnitario(precioFinal);
            detalle.setSubtotal(subtotal);
            detalle.setBodega(bodega != null ? bodega : producto.getBodega());
            detallesGuardados.add(detalle);

            // Restar Stock de forma segura frente a nulos
            producto.setStockActual(stockDisponible.subtract(cantidadTotal));
            productosAActualizar.add(producto);

            // Registrar en Kardex con protección de longitud VARCHAR(255)
            MovimientoInventario mov = new MovimientoInventario();
            mov.setProducto(producto);
            mov.setTipoMovimiento("SALIDA");
            mov.setCantidad(cantidadTotal);
            mov.setBodega(bodega != null ? bodega : producto.getBodega());
            mov.setMotivo(motivoVenta);
            mov.setUsuarioResponsable(usuarioActual);
            movimientosAGuardar.add(mov);
        }

        if (!productosAActualizar.isEmpty()) {
            productoRepository.saveAll(productosAActualizar);
            movimientoInventarioRepository.saveAll(movimientosAGuardar);
        }

        // Aplicar descuento comercial (promociones o descuento autorizado) distribuyéndolo en detalles para mantener cuadre contable exacto
        if (dto.getDescuentoTotal() != null && dto.getDescuentoTotal().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal desc = dto.getDescuentoTotal().setScale(2, java.math.RoundingMode.HALF_UP);
            if (desc.compareTo(totalVenta) >= 0) {
                throw new RuntimeException("El descuento total no puede ser igual o mayor al importe bruto de la venta.");
            }
            BigDecimal restanteDesc = desc;
            for (int i = 0; i < detallesGuardados.size() && restanteDesc.compareTo(BigDecimal.ZERO) > 0; i++) {
                VentaDetalle det = detallesGuardados.get(i);
                BigDecimal maxRebaja = det.getSubtotal().subtract(new BigDecimal("0.01"));
                if (maxRebaja.compareTo(BigDecimal.ZERO) <= 0) continue;
                BigDecimal rebaja = restanteDesc.min(maxRebaja);
                det.setSubtotal(det.getSubtotal().subtract(rebaja).setScale(2, java.math.RoundingMode.HALF_UP));
                if (det.getCantidad() != null && det.getCantidad().compareTo(BigDecimal.ZERO) > 0) {
                    det.setPrecioUnitario(det.getSubtotal().divide(det.getCantidad(), 2, java.math.RoundingMode.HALF_UP));
                }
                restanteDesc = restanteDesc.subtract(rebaja);
            }
            BigDecimal aplicado = desc.subtract(restanteDesc);
            totalVenta = totalVenta.subtract(aplicado).setScale(2, java.math.RoundingMode.HALF_UP);
        }

        if (totalVenta.compareTo(BigDecimal.ZERO) <= 0) {
            throw new RuntimeException("El importe total de la venta debe ser mayor a cero.");
        }

        venta.setTotal(totalVenta);

        if (esCredito) {
            if (venta.getCliente() == null && dto.getIdCliente() == null) {
                throw new RuntimeException("Para registrar una venta al Crédito (Fiado) es obligatorio seleccionar o registrar un Cliente.");
            }
            Cliente cliente = clienteBloqueado;
            if (cliente == null) {
                Long idCliente = dto.getIdCliente() != null ? dto.getIdCliente() : venta.getCliente().getIdCliente();
                cliente = clienteRepository.findByIdForUpdateAndBodega(idCliente, idBodega)
                        .orElseThrow(() -> new RuntimeException("Cliente no encontrado para crédito con ID: " + idCliente));
            }
            venta.setCliente(cliente);

            BigDecimal saldoActual = cliente.getSaldoDeudor() != null ? cliente.getSaldoDeudor() : BigDecimal.ZERO;
            BigDecimal nuevoSaldo = saldoActual.add(totalVenta);
            BigDecimal limite = cliente.getLimiteCredito() != null ? cliente.getLimiteCredito() : new BigDecimal("200.00");

            if (nuevoSaldo.compareTo(limite) > 0) {
                throw new RuntimeException("Límite de crédito excedido para " + cliente.getNombreCompleto() +
                        ". Límite: S/ " + limite.toPlainString() + ", Saldo resultante: S/ " + nuevoSaldo.toPlainString());
            }
            cliente.setSaldoDeudor(nuevoSaldo);
            clienteRepository.save(cliente);
        }

        // Auditoría de Caja: Monto recibido en efectivo y vuelto entregado
        boolean esEfectivo = venta.getMetodoPago() == null || "Efectivo".equalsIgnoreCase(venta.getMetodoPago());
        if (esEfectivo && dto.getMontoRecibido() != null && dto.getMontoRecibido().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal recibido = dto.getMontoRecibido().setScale(2, java.math.RoundingMode.HALF_UP);
            if (recibido.compareTo(totalVenta) < 0) {
                throw new RuntimeException("El monto recibido en efectivo (S/ " + recibido + ") es menor al total de la venta (S/ " + totalVenta + ").");
            }
            venta.setMontoRecibido(recibido);
            venta.setVuelto(recibido.subtract(totalVenta).setScale(2, java.math.RoundingMode.HALF_UP));
        }

        // Módulo SUNAT: Reglas de Negocio Tributarias
        String tipoSolicitado = (dto.getTipoComprobante() != null && !dto.getTipoComprobante().isBlank())
                ? dto.getTipoComprobante().trim().toUpperCase()
                : null;

        boolean sunatActivo = bodega != null && Boolean.TRUE.equals(bodega.getFacturacionSunatActiva());

        boolean esFactura = "FACTURA_ELECTRONICA".equals(tipoSolicitado) || "FACTURA".equals(tipoSolicitado);

        // 1. Restricción por Régimen Tributario (Nuevo RUS solo emite Boletas y Tickets)
        if (esFactura) {
            throw new RuntimeException("La emisión de facturas se encuentra deshabilitada en CajaYa POS. La plataforma está configurada exclusivamente para el Régimen Nuevo RUS (Boletas de Venta electrónicas y Tickets comerciales).");
        }

        // 2. Identificación Obligatoria: Boletas de Venta >= S/ 700.00 requieren DNI/RUC válido
        boolean esBoleta = !esFactura && (sunatActivo || "BOLETA_ELECTRONICA".equals(tipoSolicitado) || "BOLETA".equals(tipoSolicitado));
        if (esBoleta && totalVenta.compareTo(new BigDecimal("700.00")) >= 0) {
            String cleanDoc = docCliente != null ? docCliente.trim() : "";
            boolean docInvalido = cleanDoc.isBlank()
                    || cleanDoc.matches("^(.)\\1+$")
                    || !cleanDoc.matches("^(?:[0-9]{8}|[0-9]{11}|[A-Za-z0-9]{8,12})$");
            if (docInvalido) {
                throw new RuntimeException("Normativa SUNAT: Para Boletas de Venta con importe igual o mayor a S/ 700.00 es obligatorio identificar al cliente con su DNI (8 dígitos), RUC (11 dígitos) o CE válido.");
            }
        }

        // 3. Generación atómica de serie y correlativo usando la Bodega ya bloqueada con FOR UPDATE
        if (sunatActivo) {
            Bodega bodegaLocked = bodegaLockedOpt.orElse(bodega);
            String tipo = esFactura ? "FACTURA_ELECTRONICA" : "BOLETA_ELECTRONICA";
            String serie = esFactura 
                    ? (bodegaLocked.getSerieFactura() != null ? bodegaLocked.getSerieFactura() : "F001")
                    : (bodegaLocked.getSerieBoleta() != null ? bodegaLocked.getSerieBoleta() : "B001");
            long correlativo = esFactura 
                    ? (bodegaLocked.getUltimoCorrelativoFactura() != null ? bodegaLocked.getUltimoCorrelativoFactura() + 1 : 1L)
                    : (bodegaLocked.getUltimoCorrelativoBoleta() != null ? bodegaLocked.getUltimoCorrelativoBoleta() + 1 : 1L);

            if (esFactura) {
                bodegaLocked.setUltimoCorrelativoFactura(correlativo);
            } else {
                bodegaLocked.setUltimoCorrelativoBoleta(correlativo);
            }
            bodegaRepository.save(bodegaLocked);

            venta.setTipoComprobante(tipo);
            venta.setSerieCorrelativo(String.format("%s-%08d", serie, correlativo));

            // Emisión y cálculo en memoria para CajaYa POS (Régimen Nuevo RUS sin dependencias HTTP externas)
            sunatRestEmissionService.despacharComprobante(venta, detallesGuardados, bodegaLocked);
        } else {
            String tipo = ("BOLETA_ELECTRONICA".equals(tipoSolicitado) || "BOLETA".equals(tipoSolicitado)) 
                    ? "BOLETA" 
                    : "TICKET";
            venta.setTipoComprobante(tipo);
            venta.setEstadoSunat(null);
            venta.setSunatHash(null);
            venta.setSunatMensaje(null);
        }

        Venta cabeceraGuardada = ventaRepository.save(venta);

        for (VentaDetalle det : detallesGuardados) {
            det.setVenta(cabeceraGuardada);
        }
        ventaDetalleRepository.saveAll(detallesGuardados);

        // Invalidar caché de métricas BI de la bodega de forma inmediata
        if (analyticsService != null) {
            analyticsService.invalidateCache(idBodega);
        }

        // Verificación y emisión post-commit de alertas de Stock Crítico (SSE) exclusivas para Administradores
        // Se ejecuta una vez confirmada y persistida la transacción para evitar falsos positivos y con deduplicación anti-spam
        if (notificacionService != null && !productosAActualizar.isEmpty()) {
            for (Producto prod : productosAActualizar) {
                BigDecimal stockActual = prod.getStockActual() != null ? prod.getStockActual() : BigDecimal.ZERO;
                BigDecimal stockMin = prod.getStockMinimo() != null ? prod.getStockMinimo() : BigDecimal.valueOf(5);
                if (stockActual.compareTo(stockMin) <= 0) {
                    try {
                        boolean agotado = stockActual.compareTo(BigDecimal.ZERO) <= 0;
                        Long idBodegaProd = bodega != null ? bodega.getIdBodega() : (prod.getBodega() != null ? prod.getBodega().getIdBodega() : idBodega);

                        // Deduplicación inteligente: evitar saturar base de datos y alertas si ya existe una alerta activa sin leer para este producto
                        boolean yaExiste = notificacionService.existeAlertaStockPendiente(idBodegaProd, prod.getIdProducto(), agotado);
                        if (!yaExiste) {
                            String meta = JSON_MAPPER.writeValueAsString(java.util.Map.of(
                                    "idProducto", prod.getIdProducto(),
                                    "nombre", prod.getNombre() != null ? prod.getNombre() : "Producto",
                                    "stockActual", stockActual,
                                    "stockMinimo", stockMin
                            ));
                            String titulo = agotado
                                    ? "🔴 Stock Agotado: " + prod.getNombre()
                                    : "⚠️ Stock Crítico: " + prod.getNombre();
                            String mensaje = "Quedan solo " + stockActual + " unidades en almacén (Mínimo: " + stockMin + "). Reponer pronto.";

                            notificacionService.crearYNotificar(
                                    bodega != null ? bodega : prod.getBodega(),
                                    null,
                                    "ADMIN",
                                    "STOCK_CRITICO",
                                    titulo,
                                    mensaje,
                                    meta,
                                    agotado ? "ALTA" : "MEDIA"
                            );
                        }
                    } catch (Exception notifEx) {
                        log.error("[VentaService] Error emitiendo alerta de stock crítico: {}", notifEx.getMessage());
                    }
                }
            }
        }

        return mapToDTO(cabeceraGuardada, detallesGuardados);
    }

    @Transactional(readOnly = true)
    public List<VentaDTO> listarTodas() {
        Long idBodega = tenantService.getCurrentBodegaId();
        List<Venta> ventas;
        // Seguridad RBAC: Los cajeros solo pueden consultar transacciones del turno de hoy
        if (!esAdmin()) {
            ZoneId zonePeru = ZoneId.of("America/Lima");
            LocalDate hoyPeru = LocalDate.now(zonePeru);
            OffsetDateTime inicio = hoyPeru.atStartOfDay(zonePeru).toOffsetDateTime();
            OffsetDateTime fin = hoyPeru.atTime(java.time.LocalTime.MAX).atZone(zonePeru).toOffsetDateTime();
            ventas = ventaRepository.findByBodega_IdBodegaAndFechaVentaBetweenOrderByFechaVentaDesc(idBodega, inicio, fin);
        } else {
            // Protección contra agotamiento de memoria: límite de 150 ventas recientes para el administrador
            ventas = ventaRepository.findTop150ByBodega_IdBodegaOrderByFechaVentaDesc(idBodega);
        }

        if (ventas.isEmpty()) {
            return java.util.Collections.emptyList();
        }

        // Eliminación de consulta N+1: Cargar todos los detalles en una única consulta batch IN
        List<Long> idsVenta = ventas.stream().map(Venta::getIdVenta).collect(Collectors.toList());
        List<VentaDetalle> todosLosDetalles = ventaDetalleRepository.findByVenta_IdVentaIn(idsVenta);
        java.util.Map<Long, List<VentaDetalle>> detallesPorVenta = todosLosDetalles.stream()
                .collect(Collectors.groupingBy(d -> d.getVenta().getIdVenta()));

        return ventas.stream().map(v -> {
            List<VentaDetalle> dets = detallesPorVenta.getOrDefault(v.getIdVenta(), java.util.Collections.emptyList());
            return mapToDTO(v, dets);
        }).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public CierreCajaDTO obtenerCierreCajaHoy() {
        ZoneId zonePeru = ZoneId.of("America/Lima");
        LocalDate hoyPeru = LocalDate.now(zonePeru);
        return obtenerCierreCajaPorFecha(hoyPeru);
    }

    @Transactional(readOnly = true)
    public CierreCajaDTO obtenerCierreCajaPorFecha(LocalDate fecha) {
        ZoneId zonePeru = ZoneId.of("America/Lima");
        LocalDate hoyPeru = LocalDate.now(zonePeru);
        if (fecha == null) {
            fecha = hoyPeru;
        }

        if (fecha.isAfter(hoyPeru)) {
            throw new RuntimeException("No se puede consultar el arqueo de caja de una fecha futura: " + fecha);
        }

        // Seguridad RBAC: Un cajero solo puede consultar el cierre de hoy, no días pasados
        if (!esAdmin() && !fecha.isEqual(hoyPeru)) {
            throw new org.springframework.security.access.AccessDeniedException(
                "No tienes permisos suficientes para consultar cierres de caja de fechas pasadas."
            );
        }

        Long idBodega = tenantService.getCurrentBodegaId();
        OffsetDateTime inicio = fecha.atStartOfDay(zonePeru).toOffsetDateTime();
        OffsetDateTime fin = fecha.atTime(java.time.LocalTime.MAX).atZone(zonePeru).toOffsetDateTime();

        List<Venta> ventas = ventaRepository.findByBodega_IdBodegaAndFechaVentaBetweenOrderByFechaVentaDesc(idBodega, inicio, fin);
        return calcularCierre(ventas, fecha.atStartOfDay(zonePeru).toOffsetDateTime());
    }

    @Transactional(readOnly = true)
    public List<CierreCajaDTO> obtenerHistorialCierres(int dias) {
        ZoneId zonePeru = ZoneId.of("America/Lima");
        LocalDate hoyPeru = LocalDate.now(zonePeru);
        int rangoDias = (dias <= 0) ? 30 : Math.min(dias, 365);
        LocalDate inicioFecha = hoyPeru.minusDays(rangoDias);

        // Seguridad RBAC: Si el usuario no es ADMIN (es cajero), solo puede ver el cierre de hoy
        if (!esAdmin()) {
            return List.of(obtenerCierreCajaHoy());
        }

        Long idBodega = tenantService.getCurrentBodegaId();
        OffsetDateTime inicio = inicioFecha.atStartOfDay(zonePeru).toOffsetDateTime();
        OffsetDateTime fin = hoyPeru.atTime(java.time.LocalTime.MAX).atZone(zonePeru).toOffsetDateTime();

        List<Venta> ventas = ventaRepository.findByBodega_IdBodegaAndFechaVentaBetweenOrderByFechaVentaDesc(idBodega, inicio, fin);

        Map<LocalDate, List<Venta>> ventasPorDia = ventas.stream()
                .filter(v -> v.getFechaVenta() != null)
                .collect(Collectors.groupingBy(v -> v.getFechaVenta().atZoneSameInstant(zonePeru).toLocalDate()));

        List<CierreCajaDTO> historial = new ArrayList<>();
        List<LocalDate> fechasOrdenadas = ventasPorDia.keySet().stream()
                .sorted(Comparator.reverseOrder())
                .collect(Collectors.toList());

        for (LocalDate dia : fechasOrdenadas) {
            List<Venta> ventasDelDia = ventasPorDia.get(dia);
            historial.add(calcularCierre(ventasDelDia, dia.atStartOfDay(zonePeru).toOffsetDateTime()));
        }

        return historial;
    }

    private CierreCajaDTO calcularCierre(List<Venta> ventas, OffsetDateTime fecha) {
        CierreCajaDTO resumen = new CierreCajaDTO();
        resumen.setFecha(fecha);

        BigDecimal totalVentas = BigDecimal.ZERO;
        BigDecimal totalEfectivo = BigDecimal.ZERO;
        BigDecimal totalEfectivoRecibido = BigDecimal.ZERO;
        BigDecimal totalVueltoEntregado = BigDecimal.ZERO;
        BigDecimal totalYape = BigDecimal.ZERO;
        BigDecimal totalPlin = BigDecimal.ZERO;
        BigDecimal totalTarjeta = BigDecimal.ZERO;
        BigDecimal totalCredito = BigDecimal.ZERO;
        int cantidadVentasValidas = 0;

        if (ventas != null) {
            for (Venta v : ventas) {
                // Seguridad contable: Excluir ventas anuladas del cálculo de ingresos y arqueo
                if ("ANULADA".equalsIgnoreCase(v.getEstado())) {
                    continue;
                }

                cantidadVentasValidas++;
                BigDecimal tot = v.getTotal() != null ? v.getTotal() : BigDecimal.ZERO;
                totalVentas = totalVentas.add(tot);

                String metodo = v.getMetodoPago() != null ? v.getMetodoPago().trim().toLowerCase() : "efectivo";
                if (metodo.contains("yape")) {
                    totalYape = totalYape.add(tot);
                } else if (metodo.contains("plin")) {
                    totalPlin = totalPlin.add(tot);
                } else if (metodo.contains("tarjeta") || metodo.contains("pos") || metodo.contains("card")) {
                    totalTarjeta = totalTarjeta.add(tot);
                } else if (metodo.contains("crédito") || metodo.contains("credito") || metodo.contains("fiado")) {
                    totalCredito = totalCredito.add(tot);
                } else {
                    totalEfectivo = totalEfectivo.add(tot);
                    BigDecimal recibido = v.getMontoRecibido() != null ? v.getMontoRecibido() : tot;
                    BigDecimal vuelto = v.getVuelto() != null ? v.getVuelto() : BigDecimal.ZERO;
                    totalEfectivoRecibido = totalEfectivoRecibido.add(recibido);
                    totalVueltoEntregado = totalVueltoEntregado.add(vuelto);
                }
            }
        }

        resumen.setCantidadVentas(cantidadVentasValidas);
        resumen.setTotalVentas(totalVentas);
        resumen.setTotalEfectivo(totalEfectivo);
        resumen.setTotalEfectivoRecibido(totalEfectivoRecibido);
        resumen.setTotalVueltoEntregado(totalVueltoEntregado);
        resumen.setTotalYape(totalYape);
        resumen.setTotalPlin(totalPlin);
        resumen.setTotalTarjeta(totalTarjeta);
        resumen.setTotalCredito(totalCredito);

        return resumen;
    }

    @Transactional
    public void anularVenta(Long idVenta) {
        anularVenta(idVenta, null);
    }

    @Transactional
    public void anularVenta(Long idVenta, String motivo) {
        // Defensa en Profundidad: El servicio valida autorización de administrador
        if (!esAdmin()) {
            throw new org.springframework.security.access.AccessDeniedException(
                "Solo un usuario con rol de Administrador puede anular ventas registradas."
            );
        }

        Long idBodega = tenantService.getCurrentBodegaId();

        // Bloqueo pesimista exclusivo restringido a la bodega activa
        Venta venta = ventaRepository.findByIdForUpdateAndBodega(idVenta, idBodega)
                .orElseThrow(() -> new RuntimeException("Venta no encontrada en su bodega con ID: " + idVenta));

        // Validación de idempotencia atómica bajo lock
        if ("ANULADA".equalsIgnoreCase(venta.getEstado())) {
            throw new RuntimeException("La venta #" + idVenta + " ya se encuentra anulada.");
        }

        List<VentaDetalle> detalles = ventaDetalleRepository.findByVenta(venta);
        String usuarioActual = obtenerUsuarioActual();
        String motivoLimpio = sanitizarTextoImpresion(
                motivo, 
                200, 
                "Anulada por usuario " + usuarioActual + " (Sin justificación especificada)"
        );

        String motivoKardex = "Anulación Venta #" + idVenta + " - Justificación: " + motivoLimpio;
        if (motivoKardex.length() > 255) {
            motivoKardex = motivoKardex.substring(0, 255);
        }

        // 1. Consolidar cantidades por producto y ordenar por idProducto ascendente
        // para prevenir interbloqueos (Deadlocks) y duplicidad de Kardex
        Map<Long, BigDecimal> cantidadesARestaurar = new LinkedHashMap<>();
        for (VentaDetalle det : detalles) {
            if (det.getProducto() != null && det.getProducto().getIdProducto() != null 
                    && det.getCantidad() != null && det.getCantidad().compareTo(BigDecimal.ZERO) > 0) {
                cantidadesARestaurar.merge(det.getProducto().getIdProducto(), det.getCantidad(), BigDecimal::add);
            }
        }

        List<Long> idsProductosOrdenados = new ArrayList<>(cantidadesARestaurar.keySet());
        Collections.sort(idsProductosOrdenados);

        // 2. Restaurar stock en inventario con bloqueo pesimista exclusivo en lote y registrar en Kardex
        if (!idsProductosOrdenados.isEmpty()) {
            Map<Long, Producto> productosBloqueados = new HashMap<>();
            for (Producto p : productoRepository.findAllByIdForUpdateAndBodega(idsProductosOrdenados, idBodega)) {
                productosBloqueados.put(p.getIdProducto(), p);
            }

            List<Producto> productosARestaurar = new ArrayList<>(idsProductosOrdenados.size());
            List<MovimientoInventario> movimientosEntrada = new ArrayList<>(idsProductosOrdenados.size());

            for (Long idProd : idsProductosOrdenados) {
                BigDecimal cantidadRestaurar = cantidadesARestaurar.get(idProd).setScale(3, java.math.RoundingMode.HALF_UP);
                Producto prod = productosBloqueados.get(idProd);
                if (prod == null) {
                    throw new RuntimeException("Producto no encontrado para reponer stock: " + idProd);
                }

                BigDecimal stockPrevio = (prod.getStockActual() != null ? prod.getStockActual() : BigDecimal.ZERO);
                prod.setStockActual(stockPrevio.add(cantidadRestaurar));
                productosARestaurar.add(prod);

                MovimientoInventario mov = new MovimientoInventario();
                mov.setProducto(prod);
                mov.setTipoMovimiento("ENTRADA");
                mov.setCantidad(cantidadRestaurar);
                mov.setMotivo(motivoKardex);
                mov.setUsuarioResponsable(usuarioActual);
                mov.setBodega(venta.getBodega() != null ? venta.getBodega() : prod.getBodega());
                movimientosEntrada.add(mov);
            }

            productoRepository.saveAll(productosARestaurar);
            movimientoInventarioRepository.saveAll(movimientosEntrada);
        }

        // 3. Soft-delete contable: Marcar como ANULADA conservando el comprobante para auditoría
        venta.setEstado("ANULADA");
        venta.setFechaAnulacion(OffsetDateTime.now(java.time.ZoneId.of("America/Lima")));
        venta.setUsuarioAnulacion(usuarioActual);
        venta.setMotivoAnulacion(motivoLimpio);

        // 4. Integridad telemática SUNAT:
        String estadoSunatActual = venta.getEstadoSunat() != null ? venta.getEstadoSunat().trim().toUpperCase() : null;
        if ("PENDIENTE_ENVIO".equals(estadoSunatActual) || "RECHAZADO".equals(estadoSunatActual) || "ERROR_ENVIO".equals(estadoSunatActual)) {
            venta.setEstadoSunat("ANULADA_LOCAL");
            venta.setSunatMensaje("Comprobante anulado localmente antes del despacho telemático a SUNAT.");
        } else if ("ACEPTADO".equals(estadoSunatActual) || "ACEPTADO_BETA".equals(estadoSunatActual)) {
            String avisoSunat = "[AVISO CONTABLE: Comprobante ACEPTADO por SUNAT (" + 
                    (venta.getSerieCorrelativo() != null ? venta.getSerieCorrelativo() : ("#" + idVenta)) + 
                    "). Para anulación tributaria ante SUNAT se requiere emitir Nota de Crédito Electrónica.]";
            String msgPrevio = venta.getSunatMensaje() != null ? venta.getSunatMensaje().trim() : "";
            if (msgPrevio.length() > 200) {
                msgPrevio = msgPrevio.substring(0, 200);
            }
            venta.setSunatMensaje(msgPrevio.isEmpty() ? avisoSunat : msgPrevio + " | " + avisoSunat);
        }

        // Revertir saldo deudor del cliente si fue venta a crédito con bloqueo pesimista
        if (venta.getCliente() != null) {
            boolean esCredito = "Crédito".equalsIgnoreCase(venta.getMetodoPago()) ||
                                "Credito".equalsIgnoreCase(venta.getMetodoPago()) ||
                                "Fiado".equalsIgnoreCase(venta.getMetodoPago());
            if (esCredito) {
                Long idCliente = venta.getCliente().getIdCliente();
                Cliente c = clienteRepository.findByIdForUpdateAndBodega(idCliente, idBodega)
                        .orElse(venta.getCliente());
                BigDecimal saldoActual = c.getSaldoDeudor() != null ? c.getSaldoDeudor() : BigDecimal.ZERO;
                BigDecimal nuevoSaldo = saldoActual.subtract(venta.getTotal());
                if (nuevoSaldo.compareTo(BigDecimal.ZERO) < 0) nuevoSaldo = BigDecimal.ZERO;
                c.setSaldoDeudor(nuevoSaldo);
                clienteRepository.save(c);
            }
        }

        ventaRepository.save(venta);

        // Invalidar caché de métricas BI para reflejar la anulación
        if (analyticsService != null) {
            analyticsService.invalidateCache(idBodega);
        }
    }

    /**
     * Reintenta el despacho telemático a SUNAT para comprobantes pendientes o con fallo de red.
     */
    @Transactional
    public VentaDTO reintentarEnvioSunat(Long idVenta) {
        Long idBodega = tenantService.getCurrentBodegaId();
        Venta venta = ventaRepository.findByIdForUpdateAndBodega(idVenta, idBodega)
                .orElseThrow(() -> new RuntimeException("Venta no encontrada con ID: " + idVenta));

        if ("ANULADA".equalsIgnoreCase(venta.getEstado())) {
            throw new RuntimeException("No se puede reenviar a SUNAT la venta #" + idVenta + " porque ha sido anulada.");
        }

        if ("ACEPTADO".equalsIgnoreCase(venta.getEstadoSunat())
                || "ACEPTADO_BETA".equalsIgnoreCase(venta.getEstadoSunat())
                || "ANULADA_LOCAL".equalsIgnoreCase(venta.getEstadoSunat())) {
            throw new RuntimeException("El comprobante " + (venta.getSerieCorrelativo() != null ? venta.getSerieCorrelativo() : ("#" + idVenta)) + " ya fue procesado o aceptado previamente por SUNAT.");
        }

        if (!"BOLETA_ELECTRONICA".equalsIgnoreCase(venta.getTipoComprobante()) &&
            !"FACTURA_ELECTRONICA".equalsIgnoreCase(venta.getTipoComprobante())) {
            throw new RuntimeException("La venta #" + idVenta + " no es un comprobante electrónico SUNAT.");
        }

        List<VentaDetalle> detalles = ventaDetalleRepository.findByVenta(venta);
        Bodega bodega = bodegaRepository.findById(idBodega).orElse(venta.getBodega());

        sunatRestEmissionService.despacharComprobante(venta, detalles, bodega);
        Venta guardada = ventaRepository.save(venta);
        return mapToDTO(guardada, detalles);
    }

    private boolean esAdmin() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getAuthorities() != null) {
            return auth.getAuthorities().stream()
                    .anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN") || a.getAuthority().equals("ROLE_SUPERADMIN"));
        }
        return false;
    }

    private String obtenerUsuarioActual() {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getName())) {
            return auth.getName();
        }
        return "SISTEMA";
    }

    private VentaDTO mapToDTO(Venta venta, List<VentaDetalle> detalles) {
        VentaDTO dto = new VentaDTO();
        dto.setIdVenta(venta.getIdVenta());
        dto.setIdCliente(venta.getCliente() != null ? venta.getCliente().getIdCliente() : null);
        dto.setClienteDocumento(venta.getClienteDocumento());
        dto.setClienteNombre(venta.getClienteNombre());
        dto.setMetodoPago(venta.getMetodoPago());
        dto.setMontoRecibido(venta.getMontoRecibido());
        dto.setVuelto(venta.getVuelto());
        dto.setTotal(venta.getTotal());
        dto.setFechaVenta(venta.getFechaVenta());
        dto.setUsuarioRegistro(venta.getUsuarioRegistro());

        // Campos de Soft-Delete y Auditoría de Anulación
        dto.setEstado(venta.getEstado() != null ? venta.getEstado() : "COMPLETADA");
        dto.setFechaAnulacion(venta.getFechaAnulacion());
        dto.setUsuarioAnulacion(venta.getUsuarioAnulacion());
        dto.setMotivoAnulacion(venta.getMotivoAnulacion());

        // Comprobantes SUNAT
        dto.setTipoComprobante(venta.getTipoComprobante() != null ? venta.getTipoComprobante() : "TICKET");
        dto.setSerieCorrelativo(venta.getSerieCorrelativo());
        dto.setEstadoSunat(venta.getEstadoSunat());
        dto.setSunatHash(venta.getSunatHash());
        dto.setSunatMensaje(venta.getSunatMensaje());
        dto.setSunatCdrUrl(venta.getSunatCdrUrl());
        dto.setSunatPdfUrl(venta.getSunatPdfUrl());
        dto.setSunatXmlUrl(venta.getSunatXmlUrl());
        dto.setIdempotencyKey(venta.getIdempotencyKey());

        dto.setDetalles(detalles.stream().map(d -> {
            VentaDetalleDTO detDto = new VentaDetalleDTO();
            detDto.setIdDetalleVenta(d.getIdDetalleVenta());
            detDto.setIdProducto(d.getProducto() != null ? d.getProducto().getIdProducto() : null);
            detDto.setNombreProducto(d.getProducto() != null ? d.getProducto().getNombre() : "Producto no disponible");
            detDto.setCantidad(d.getCantidad());
            detDto.setPrecioUnitario(d.getPrecioUnitario());
            detDto.setSubtotal(d.getSubtotal());
            return detDto;
        }).collect(Collectors.toList()));

        return dto;
    }

    /**
     * Sanitiza cadenas de texto para prevenir inyecciones de comandos en impresoras
     * térmicas (ESC/POS) y neutralizar caracteres de control ASCII (0-31, 127).
     */
    private String sanitizarTextoImpresion(String texto, int maxLen, String defaultValue) {
        if (texto == null || texto.isBlank()) {
            return defaultValue;
        }
        // Elimina caracteres de control ASCII (ej. ESC \x1B, NUL \x00) y tags peligrosos
        String limpio = texto.replaceAll("[\\p{Cntrl}]", " ")
                             .replaceAll("[<>]", "")
                             .replaceAll("\\s+", " ")
                             .trim();
        if (limpio.isBlank()) {
            return defaultValue;
        }
        return (limpio.length() > maxLen) ? limpio.substring(0, maxLen) : limpio;
    }

    @Transactional(readOnly = true)
    public byte[] exportarCsv(Integer mes, Integer anio) {
        Long idBodega = tenantService.getCurrentBodegaId();
        List<Venta> ventas;

        if (anio != null) {
            int mInicio = (mes != null) ? mes : 1;
            int mFin = (mes != null) ? mes : 12;
            ZoneId zonePeru = ZoneId.of("America/Lima");
            LocalDate dInicio = LocalDate.of(anio, mInicio, 1);
            LocalDate dFin = LocalDate.of(anio, mFin, dInicio.withMonth(mFin).lengthOfMonth());
            OffsetDateTime inicio = dInicio.atStartOfDay(zonePeru).toOffsetDateTime();
            OffsetDateTime fin = dFin.atTime(java.time.LocalTime.MAX).atZone(zonePeru).toOffsetDateTime();
            ventas = ventaRepository.findByBodega_IdBodegaAndFechaVentaBetweenOrderByFechaVentaDesc(idBodega, inicio, fin);
        } else {
            // Protección de memoria: limitar a las últimas 150 ventas si no se especifica año
            ventas = ventaRepository.findTop150ByBodega_IdBodegaOrderByFechaVentaDesc(idBodega);
        }

        StringBuilder sb = new StringBuilder();
        sb.append("IDVenta,FechaHora,TipoComprobante,SerieNumero,Cliente,Documento,MetodoPago,Total,EstadoSUNAT,EstadoVenta\r\n");

        for (Venta v : ventas) {
            sb.append(v.getIdVenta()).append(",")
              .append(v.getFechaVenta() != null ? v.getFechaVenta().toString() : "").append(",")
              .append(escapeCsv(v.getTipoComprobante() != null ? v.getTipoComprobante() : "TICKET")).append(",")
              .append(escapeCsv(v.getSerieCorrelativo() != null ? v.getSerieCorrelativo() : ("#" + v.getIdVenta()))).append(",")
              .append(escapeCsv(v.getClienteNombre() != null ? v.getClienteNombre() : "Público General")).append(",")
              .append(escapeCsv(v.getClienteDocumento() != null ? v.getClienteDocumento() : "-")).append(",")
              .append(escapeCsv(v.getMetodoPago() != null ? v.getMetodoPago() : "Efectivo")).append(",")
              .append(v.getTotal() != null ? v.getTotal().toPlainString() : "0.00").append(",")
              .append(escapeCsv(v.getEstadoSunat() != null ? v.getEstadoSunat() : "NO_APLICA")).append(",")
              .append(escapeCsv(v.getEstado() != null ? v.getEstado() : "COMPLETADA"))
              .append("\r\n");
        }

        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] content = sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] result = new byte[bom.length + content.length];
        System.arraycopy(bom, 0, result, 0, bom.length);
        System.arraycopy(content, 0, result, bom.length, content.length);
        return result;
    }

    private String escapeCsv(String value) {
        if (value == null) return "";
        String clean = value.trim();
        if (clean.startsWith("=") || clean.startsWith("+") || clean.startsWith("-") || clean.startsWith("@") || clean.startsWith("\t") || clean.startsWith("\r")) {
            clean = "'" + clean;
        }
        if (clean.contains(",") || clean.contains("\"") || clean.contains("\n") || clean.contains("\r")) {
            clean = "\"" + clean.replace("\"", "\"\"") + "\"";
        }
        return clean;
    }
}
