package com.bodega.backend.controller;

import com.bodega.backend.dto.PromocionDTO;
import com.bodega.backend.service.PromocionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PromocionControllerTest {

    @Mock
    private PromocionService promocionService;

    @InjectMocks
    private PromocionController controller;

    @Test
    void testListarPermiteLecturaParaCajeroYAdmin() throws NoSuchMethodException {
        PromocionDTO promo = PromocionDTO.builder()
                .idPromocion(1L)
                .titulo("2x1 Gaseosas")
                .tipoPromocion("PORCENTAJE")
                .valorDescuento(new BigDecimal("10.00"))
                .activo(true)
                .build();
        when(promocionService.listarPromociones()).thenReturn(List.of(promo));

        ResponseEntity<List<PromocionDTO>> resp = controller.listar();
        assertEquals(200, resp.getStatusCode().value());
        assertNotNull(resp.getBody());
        assertEquals(1, resp.getBody().size());

        Method listar = PromocionController.class.getMethod("listar");
        PreAuthorize auth = listar.getAnnotation(PreAuthorize.class);
        assertNotNull(auth);
        assertTrue(auth.value().contains("'CAJERO'"));
        assertTrue(auth.value().contains("'ADMIN'"));
        assertTrue(auth.value().contains("'SUPERADMIN'"));
    }

    @Test
    void testEndpointsMutacionYSugerenciasSiguenRestringidosAAdmin() throws NoSuchMethodException {
        List<Method> adminOnlyMethods = List.of(
                PromocionController.class.getMethod("obtenerSugerenciasHuesos"),
                PromocionController.class.getMethod("crear", PromocionDTO.class),
                PromocionController.class.getMethod("actualizar", Long.class, PromocionDTO.class),
                PromocionController.class.getMethod("cambiarEstado", Long.class, Map.class),
                PromocionController.class.getMethod("eliminar", Long.class)
        );

        for (Method m : adminOnlyMethods) {
            PreAuthorize auth = m.getAnnotation(PreAuthorize.class);
            assertNotNull(auth, "Falta @PreAuthorize en " + m.getName());
            assertFalse(auth.value().contains("CAJERO"), m.getName() + " no debe permitir CAJERO");
            assertTrue(auth.value().contains("'ADMIN'"));
            assertTrue(auth.value().contains("'SUPERADMIN'"));
        }
    }
}
