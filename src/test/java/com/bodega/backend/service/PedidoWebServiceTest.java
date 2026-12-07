package com.bodega.backend.service;

import com.bodega.backend.dto.*;
import com.bodega.backend.entity.Bodega;
import com.bodega.backend.entity.PedidoWeb;
import com.bodega.backend.entity.Producto;
import com.bodega.backend.entity.Promocion;
import com.bodega.backend.repository.PedidoWebRepository;
import com.bodega.backend.repository.ProductoRepository;
import com.bodega.backend.repository.PromocionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PedidoWebServiceTest {

    @Mock
    private PedidoWebRepository pedidoWebRepository;

    @Mock
    private ProductoRepository productoRepository;

    @Mock
    private NotificacionService notificacionService;

    @InjectMocks
    private PedidoWebService service;

    private Bodega bodega;
    private Producto producto;

    @BeforeEach
    void setUp() {
        bodega = new Bodega();
        bodega.setIdBodega(1L);
        bodega.setNombreComercial("Bodega Karliz");

        producto = new Producto();
        producto.setIdProducto(100L);
        producto.setNombre("Inca Kola 500ml");
        producto.setPrecioVenta(new BigDecimal("3.50"));
    }

    @Test
    void testVerificarRevisionZeroDbHitCuandoCacheado() {
        when(pedidoWebRepository.countByBodegaIdBodegaAndEstado(1L, "PENDIENTE")).thenReturn(3L);

        // Primera llamada inicializa la caché de conteo
        RevisionPedidosDTO rev1 = service.verificarRevision(1L, 0L);
        assertNotNull(rev1);
        assertEquals(3L, rev1.getConteoPendientes());

        // Segunda llamada con misma o posterior revisión no debe volver a consultar DB
        RevisionPedidosDTO rev2 = service.verificarRevision(1L, rev1.getRevision());
        assertFalse(rev2.isHayCambio());
        assertEquals(3L, rev2.getConteoPendientes());

        // Verificar que count sólo se llamó 1 vez gracias a computeIfAbsent en memoria
        verify(pedidoWebRepository, times(1)).countByBodegaIdBodegaAndEstado(1L, "PENDIENTE");
    }

    @Test
    void testRegistrarPedidoWebPublicoGeneraCodigoEIncrementaRevision() {
        PedidoWebCreacionDTO dto = PedidoWebCreacionDTO.builder()
                .nombreCliente("María Flores")
                .telefonoCliente("999888777")
                .notas("Llego a las 5pm")
                .total(new BigDecimal("7.00"))
                .ahorroPromociones(new BigDecimal("1.00"))
                .incluyeRetornables(true)
                .items(List.of(
                        PedidoWebDetalleCreacionDTO.builder()
                                .idProducto(100L)
                                .nombre("Inca Kola 500ml")
                                .cantidad(new BigDecimal("2.0"))
                                .precioUnitario(new BigDecimal("3.50"))
                                .subtotal(new BigDecimal("7.00"))
                                .badge("PROMO")
                                .build()
                ))
                .build();

        when(productoRepository.findAllById(anyIterable())).thenReturn(List.of(producto));
        when(pedidoWebRepository.save(any(PedidoWeb.class))).thenAnswer(inv -> {
            PedidoWeb p = inv.getArgument(0);
            p.setIdPedidoWeb(50L);
            p.setFechaCreacion(OffsetDateTime.now());
            return p;
        });

        PedidoWebDTO resultado = service.registrarPedidoWebPublico(bodega, dto);

        assertNotNull(resultado);
        assertEquals(50L, resultado.getIdPedidoWeb());
        assertNotNull(resultado.getCodigoPedido());
        assertTrue(resultado.getCodigoPedido().startsWith("#W-") || resultado.getCodigoPedido().startsWith("WEB-"));
        assertEquals("María Flores", resultado.getNombreCliente());
        assertEquals("PENDIENTE", resultado.getEstado());
        assertEquals(1, resultado.getItems().size());
        assertEquals("Inca Kola 500ml", resultado.getItems().get(0).getNombre());

        // Verificar que la revisión en memoria aumentó
        RevisionPedidosDTO rev = service.verificarRevision(1L, 0L);
        assertTrue(rev.isHayCambio());
        assertTrue(rev.getRevision() >= 1L);

        // Verificar que se emitió la notificación SSE en tiempo real para mostrador
        verify(notificacionService, times(1)).crearYNotificar(
                eq(bodega),
                isNull(),
                eq("TODOS"),
                eq("NUEVO_PEDIDO_WEB"),
                anyString(),
                anyString(),
                anyString(),
                eq("ALTA")
        );
    }

    @Test
    void testActualizarEstadoACargadoEnPos() {
        PedidoWeb pedidoExistente = PedidoWeb.builder()
                .idPedidoWeb(10L)
                .bodega(bodega)
                .codigoPedido("#W-1234")
                .nombreCliente("Pedro")
                .estado("PENDIENTE")
                .total(new BigDecimal("15.00"))
                .detalles(new ArrayList<>())
                .build();

        when(pedidoWebRepository.findByIdPedidoWebAndBodegaIdBodega(10L, 1L))
                .thenReturn(Optional.of(pedidoExistente));
        when(pedidoWebRepository.save(any(PedidoWeb.class))).thenAnswer(inv -> inv.getArgument(0));

        PedidoWebDTO actualizado = service.actualizarEstado(1L, 10L, "CARGADO_EN_POS");

        assertNotNull(actualizado);
        assertEquals("CARGADO_EN_POS", actualizado.getEstado());
        verify(pedidoWebRepository).save(any(PedidoWeb.class));
    }

    @Test
    void testListarPedidosFiltraPorEstado() {
        PedidoWeb p = PedidoWeb.builder()
                .idPedidoWeb(1L)
                .bodega(bodega)
                .codigoPedido("#W-1111")
                .nombreCliente("Ana")
                .estado("PENDIENTE")
                .total(new BigDecimal("20.00"))
                .build();

        when(pedidoWebRepository.findByBodegaIdBodegaAndEstadoOrderByFechaCreacionDesc(
                eq(1L), eq("PENDIENTE"), any(PageRequest.class)
        )).thenReturn(List.of(p));

        List<PedidoWebDTO> lista = service.listarPedidos(1L, "PENDIENTE", 10);
        assertEquals(1, lista.size());
        assertEquals("#W-1111", lista.get(0).getCodigoPedido());
    }

    @Test
    void testEliminarPedido() {
        PedidoWeb pedido = PedidoWeb.builder()
                .idPedidoWeb(20L)
                .bodega(bodega)
                .codigoPedido("#W-9999")
                .nombreCliente("Rosa")
                .estado("PENDIENTE")
                .build();

        when(pedidoWebRepository.findByIdPedidoWebAndBodegaIdBodega(20L, 1L))
                .thenReturn(Optional.of(pedido));

        service.eliminarPedido(1L, 20L);

        verify(pedidoWebRepository).delete(pedido);
    }

    @Test
    void testRegistrarPedidoWebPublicoRechazaProductoDeOtraBodega() {
        Bodega bodegaAjena = new Bodega();
        bodegaAjena.setIdBodega(99L);

        Producto productoAjeno = new Producto();
        productoAjeno.setIdProducto(777L);
        productoAjeno.setNombre("Arroz Costeño 1kg");
        productoAjeno.setBodega(bodegaAjena);
        productoAjeno.setEstado(true);
        productoAjeno.setStockActual(new BigDecimal("10.000"));
        productoAjeno.setPrecioVenta(new BigDecimal("5.00"));

        PedidoWebCreacionDTO dto = PedidoWebCreacionDTO.builder()
                .nombreCliente("Carlos Diaz")
                .telefonoCliente("912345678")
                .total(new BigDecimal("5.00"))
                .items(List.of(
                        PedidoWebDetalleCreacionDTO.builder()
                                .idProducto(777L)
                                .nombre("Arroz Costeño 1kg")
                                .cantidad(BigDecimal.ONE)
                                .precioUnitario(new BigDecimal("5.00"))
                                .subtotal(new BigDecimal("5.00"))
                                .build()
                ))
                .build();

        when(productoRepository.findAllById(anyIterable())).thenReturn(List.of(productoAjeno));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> service.registrarPedidoWebPublico(bodega, dto));
        assertTrue(ex.getMessage().contains("777"));
        verify(pedidoWebRepository, never()).save(any(PedidoWeb.class));
    }

    @Test
    void testRegistrarPedidoWebPublicoRecalculaPreciosServidorYAhorroMaximo() {
        producto.setBodega(bodega);
        producto.setEstado(true);
        producto.setStockActual(new BigDecimal("20.000"));
        producto.setPrecioVenta(new BigDecimal("3.50"));

        PedidoWebCreacionDTO dto = PedidoWebCreacionDTO.builder()
                .nombreCliente("Lucia Gomez")
                .telefonoCliente("987654321")
                .total(new BigDecimal("0.01"))
                .ahorroPromociones(new BigDecimal("100.00"))
                .items(List.of(
                        PedidoWebDetalleCreacionDTO.builder()
                                .idProducto(100L)
                                .nombre("Inca Kola 500ml")
                                .cantidad(new BigDecimal("2"))
                                .precioUnitario(new BigDecimal("0.01"))
                                .subtotal(new BigDecimal("0.02"))
                                .build()
                ))
                .build();

        when(productoRepository.findAllById(anyIterable())).thenReturn(List.of(producto));
        when(pedidoWebRepository.save(any(PedidoWeb.class))).thenAnswer(inv -> {
            PedidoWeb saved = inv.getArgument(0);
            saved.setIdPedidoWeb(61L);
            return saved;
        });

        PedidoWebDTO res = service.registrarPedidoWebPublico(bodega, dto);

        assertEquals(new BigDecimal("4.20"), res.getAhorroPromociones());
        assertEquals(new BigDecimal("2.80"), res.getTotal());
        assertEquals(new BigDecimal("3.50"), res.getItems().get(0).getPrecioUnitario());
        assertEquals(new BigDecimal("7.00"), res.getItems().get(0).getSubtotal());
    }

    @Test
    void testComboEnPedidoWebExigeProductosEmparejados() {
        PromocionRepository promoRepoMock = mock(PromocionRepository.class);
        PedidoWebService serviceConPromos = new PedidoWebService(
                pedidoWebRepository, productoRepository, notificacionService, promoRepoMock
        );

        producto.setBodega(bodega);
        producto.setEstado(true);
        producto.setStockActual(new BigDecimal("20"));
        producto.setPrecioVenta(new BigDecimal("10.00"));

        Producto producto2 = new Producto();
        producto2.setIdProducto(200L);
        producto2.setBodega(bodega);
        producto2.setNombre("Galleta Casino");
        producto2.setEstado(true);
        producto2.setStockActual(new BigDecimal("20"));
        producto2.setPrecioVenta(new BigDecimal("6.00"));

        Promocion combo50 = Promocion.builder()
                .idPromocion(55L)
                .bodega(bodega)
                .titulo("Combo 50%")
                .tipoPromocion("PORCENTAJE")
                .alcance("COMBO")
                .valorDescuento(new BigDecimal("50"))
                .idProductoPrincipal(100L)
                .idProductoSecundario(200L)
                .activo(true)
                .build();

        when(promoRepoMock.findByBodega_IdBodegaAndActivoTrue(1L)).thenReturn(List.of(combo50));
        when(pedidoWebRepository.save(any(PedidoWeb.class))).thenAnswer(inv -> {
            PedidoWeb saved = inv.getArgument(0);
            saved.setIdPedidoWeb(88L);
            return saved;
        });

        // Caso 1: Sólo lleva producto 100L (sin pareja 200L) e intenta reclamar ahorro de S/ 5.00
        when(productoRepository.findAllById(anyIterable())).thenReturn(List.of(producto));
        PedidoWebCreacionDTO soloUno = PedidoWebCreacionDTO.builder()
                .nombreCliente("Cliente Suelto")
                .ahorroPromociones(new BigDecimal("5.00"))
                .items(List.of(
                        PedidoWebDetalleCreacionDTO.builder()
                                .idProducto(100L)
                                .cantidad(BigDecimal.ONE)
                                .build()
                ))
                .build();

        PedidoWebDTO resSoloUno = serviceConPromos.registrarPedidoWebPublico(bodega, soloUno);
        assertEquals(new BigDecimal("0.00"), resSoloUno.getAhorroPromociones());
        assertEquals(new BigDecimal("10.00"), resSoloUno.getTotal());

        // Caso 2: Lleva 2x producto 100L + 1x producto 200L -> solo 1 par emparejado obtiene 50% (ahorro S/ 8.00 sobre S/ 26.00 = S/ 18.00)
        when(productoRepository.findAllById(anyIterable())).thenReturn(List.of(producto, producto2));
        PedidoWebCreacionDTO dosYUno = PedidoWebCreacionDTO.builder()
                .nombreCliente("Cliente Combo")
                .ahorroPromociones(new BigDecimal("13.00"))
                .items(List.of(
                        PedidoWebDetalleCreacionDTO.builder().idProducto(100L).cantidad(new BigDecimal("2")).build(),
                        PedidoWebDetalleCreacionDTO.builder().idProducto(200L).cantidad(BigDecimal.ONE).build()
                ))
                .build();

        PedidoWebDTO resDosYUno = serviceConPromos.registrarPedidoWebPublico(bodega, dosYUno);
        assertEquals(new BigDecimal("8.00"), resDosYUno.getAhorroPromociones());
        assertEquals(new BigDecimal("18.00"), resDosYUno.getTotal());
    }
}
