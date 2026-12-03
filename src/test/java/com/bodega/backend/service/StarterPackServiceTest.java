package com.bodega.backend.service;

import com.bodega.backend.entity.Bodega;
import com.bodega.backend.entity.Proveedor;
import com.bodega.backend.repository.BodegaRepository;
import com.bodega.backend.repository.CategoriaRepository;
import com.bodega.backend.repository.ProductoRepository;
import com.bodega.backend.repository.ProveedorRepository;
import com.bodega.backend.repository.StarterPackPresetRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StarterPackServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private BodegaRepository bodegaRepository;

    @Mock
    private CategoriaRepository categoriaRepository;

    @Mock
    private ProductoRepository productoRepository;

    @Mock
    private StarterPackPresetRepository starterPackPresetRepository;

    @Mock
    private ProveedorRepository proveedorRepository;

    private StarterPackService starterPackService;

    @BeforeEach
    void setUp() {
        starterPackService = new StarterPackService(
                jdbcTemplate,
                bodegaRepository,
                categoriaRepository,
                productoRepository,
                starterPackPresetRepository,
                proveedorRepository
        );
    }

    @Test
    @DisplayName("Debe contener los 25 distribuidores y fabricantes oficiales canónicos del Perú")
    void testProveedoresCanonicosContiene25ProveedoresReales() {
        assertEquals(25, StarterPackService.PROVEEDORES_CANONICOS.length);

        Set<String> rucs = new HashSet<>();
        for (String[] prov : StarterPackService.PROVEEDORES_CANONICOS) {
            assertEquals(4, prov.length);
            String ruc = prov[0];
            String razonSocial = prov[1];
            String direccion = prov[2];
            String telefono = prov[3];

            assertTrue(ruc.matches("20\\d{9}"), "El RUC debe tener 11 dígitos y empezar con 20: " + ruc);
            assertFalse(razonSocial.isBlank(), "La razón social no debe estar vacía");
            assertFalse(direccion.isBlank(), "La dirección no debe estar vacía");
            assertFalse(telefono.isBlank(), "El teléfono no debe estar vacío");
            rucs.add(ruc);
        }
        assertEquals(25, rucs.size(), "Todos los 25 RUCs deben ser únicos");
    }

    @Test
    @DisplayName("El 100% de los productos del catálogo de 407 ítems debe resolver a un RUC oficial válido")
    void testTodosLosProductosResuelvenAProveedorOficialValido() {
        Set<String> rucsOficiales = new HashSet<>();
        for (String[] prov : StarterPackService.PROVEEDORES_CANONICOS) {
            rucsOficiales.add(prov[0]);
        }

        Map<String, Integer> conteoPorRuc = new HashMap<>();
        for (String[] prod : StarterPackService.PRODUCTOS_STARTER_PACK) {
            String ean = prod[0];
            String nombre = prod[1];
            String marca = prod[2];
            String categoria = prod[3];

            String rucResuelto = StarterPackService.resolverRucProveedor(marca, nombre, categoria);
            assertNotNull(rucResuelto, "El RUC no puede ser nulo para " + nombre);
            assertTrue(rucsOficiales.contains(rucResuelto),
                    "El RUC resuelto '" + rucResuelto + "' para producto '" + nombre + "' debe pertenecer a los 25 oficiales");

            conteoPorRuc.merge(rucResuelto, 1, Integer::sum);
        }

        // Verificar que los principales distribuidores tengan catálogo asignado
        assertTrue(conteoPorRuc.getOrDefault(StarterPackService.RUC_ARCA_CONTINENTAL, 0) > 0, "Arca Continental debe tener productos");
        assertTrue(conteoPorRuc.getOrDefault(StarterPackService.RUC_BACKUS, 0) > 0, "Backus debe tener productos");
        assertTrue(conteoPorRuc.getOrDefault(StarterPackService.RUC_ALICORP, 0) > 0, "Alicorp debe tener productos");
        assertTrue(conteoPorRuc.getOrDefault(StarterPackService.RUC_GLORIA, 0) > 0, "Gloria debe tener productos");
        assertTrue(conteoPorRuc.getOrDefault(StarterPackService.RUC_NESTLE, 0) > 0, "Nestlé debe tener productos");
        assertTrue(conteoPorRuc.getOrDefault(StarterPackService.RUC_PEPSICO, 0) > 0, "Pepsico debe tener productos");
    }

    @Test
    @DisplayName("asegurarProveedoresCanonicos desactiva mayoristas falsos y registra proveedores canónicos")
    void testAsegurarProveedoresCanonicos() {
        Bodega bodega = new Bodega();
        bodega.setIdBodega(1L);
        bodega.setNombreComercial("Bodega Karliz");

        when(proveedorRepository.findByBodega_IdBodegaAndRuc(eq(1L), anyString())).thenReturn(Optional.empty());
        when(proveedorRepository.save(any(Proveedor.class))).thenAnswer(invocation -> {
            Proveedor p = invocation.getArgument(0);
            p.setIdProveedor(100L);
            return p;
        });

        Map<String, Proveedor> resultado = starterPackService.asegurarProveedoresCanonicos(bodega);

        assertEquals(25, resultado.size());
        verify(jdbcTemplate, times(1)).update(contains("UPDATE proveedores SET estado = false"), eq(1L));
        verify(proveedorRepository, times(25)).save(any(Proveedor.class));
    }

    @Test
    @DisplayName("El Starter Pack debe incluir Casino (S/ 1.20 y Torre S/ 2.80), Tentación (S/ 1.20), Glacitas (S/ 1.20) y Choco ¡Bum! (S/ 1.20) sin códigos duplicados")
    void testCatalogoGalletasYCodigosBarrasUnicos() {
        Set<String> eans = new HashSet<>();
        Map<String, String[]> porEan = new HashMap<>();

        for (String[] prod : StarterPackService.PRODUCTOS_STARTER_PACK) {
            String ean = prod[0];
            assertTrue(eans.add(ean), "Código de barras duplicado en PRODUCTOS_STARTER_PACK: " + ean);
            porEan.put(ean, prod);
        }

        // Individuales a S/ 1.20
        List<String> eansIndividuales120 = List.of(
                "7750115010059", // Casino Fresa 68g
                "7750115010301", // Casino Menta 68g
                "7750115010318", // Casino Chocolate 68g
                "7750115010356", // Casino Lúcuma 68g
                "7750115010373", // Casino Vainilla 68g
                "7750115010380", // Casino Alfajor 68g
                "7750115010397", // Casino Coco 68g
                "7750115010073", // Tentación Chocolate 70g
                "7750115010325", // Tentación Vainilla 70g
                "7750115010363", // Tentación Naranja 70g
                "7750243077637", // Tentación Coco 70g
                "7750243031455", // Glacitas Toffee 32g
                "7750243031486", // Glacitas Choconieve 32g
                "7750243031448", // Glacitas Fresa 32g
                "7750243031479", // Glacitas Chocolate 32g
                "7750243082693"  // Choco ¡Bum! 33g
        );
        for (String ean : eansIndividuales120) {
            assertTrue(porEan.containsKey(ean), "Falta presentación individual " + ean);
            assertEquals("1.20", porEan.get(ean)[4], "Precio esperado S/ 1.20 para " + porEan.get(ean)[1]);
            assertEquals(StarterPackService.RUC_ALICORP,
                    StarterPackService.resolverRucProveedor(porEan.get(ean)[2], porEan.get(ean)[1], porEan.get(ean)[3]));
        }

        // Casino Torre 129g a S/ 2.80
        List<String> eansTorre280 = List.of(
                "7750243010115", "7750243010122", "7750243010139",
                "7750243010146", "7750243010153", "7750243010160", "7750243010177"
        );
        for (String ean : eansTorre280) {
            assertTrue(porEan.containsKey(ean), "Falta Casino Torre " + ean);
            assertEquals("2.80", porEan.get(ean)[4], "Precio esperado S/ 2.80 para " + porEan.get(ean)[1]);
        }

        // Verificar que cada sabor/presentación tenga su packshot específico
        assertEquals("packshots/galleta_casino_fresa.png", porEan.get("7750115010059")[6]);
        assertEquals("packshots/galleta_casino_menta.png", porEan.get("7750115010301")[6]);
        assertEquals("packshots/galleta_casino_chocolate.png", porEan.get("7750115010318")[6]);
        assertEquals("packshots/galleta_casino_lucuma.png", porEan.get("7750115010356")[6]);
        assertEquals("packshots/galleta_casino_vainilla.png", porEan.get("7750115010373")[6]);
        assertEquals("packshots/galleta_casino_alfajor.png", porEan.get("7750115010380")[6]);
        assertEquals("packshots/galleta_casino_coco.png", porEan.get("7750115010397")[6]);
        assertEquals("packshots/galleta_casino.png", porEan.get("7750243010115")[6]);
        assertEquals("packshots/galleta_casino_torre_menta.png", porEan.get("7750243010122")[6]);
        assertEquals("packshots/galleta_tentacion_chocolate.png", porEan.get("7750115010073")[6]);
        assertEquals("packshots/galleta_tentacion_vainilla.png", porEan.get("7750115010325")[6]);
        assertEquals("packshots/galleta_tentacion_naranja.png", porEan.get("7750115010363")[6]);
        assertEquals("packshots/galleta_tentacion_coco.png", porEan.get("7750243077637")[6]);
        assertEquals("packshots/galleta_glacitas_toffee.png", porEan.get("7750243031455")[6]);
        assertEquals("packshots/galleta_glacitas_choconieve.png", porEan.get("7750243031486")[6]);
        assertEquals("packshots/galleta_glacitas_fresa.png", porEan.get("7750243031448")[6]);
        assertEquals("packshots/galleta_glacitas_chocolate.png", porEan.get("7750243031479")[6]);
        assertEquals("packshots/galleta_choco_bum.png", porEan.get("7750243082693")[6]);
    }
}
