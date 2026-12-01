package com.bodega.backend.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PromocionDTO {
    private Long idPromocion;
    private Long idBodega;
    @Size(max = 120, message = "El título no puede superar 120 caracteres")
    private String titulo;
    @Size(max = 300, message = "La descripción no puede superar 300 caracteres")
    private String descripcion;
    @Size(max = 30)
    private String tipoPromocion; // PORCENTAJE, MONTO_FIJO, DOS_POR_UNO, TRES_POR_DOS, COMBO_HUESO
    @Size(max = 30)
    private String alcance;       // CATEGORIA, MARCA, PRODUCTO, COMBO
    @DecimalMin(value = "0.00", message = "El valor del descuento no puede ser negativo")
    private BigDecimal valorDescuento;
    @Size(max = 100)
    private String categoriaObjetivo;
    @Size(max = 100)
    private String marcaObjetivo;
    private Long idProductoPrincipal;
    private String nombreProductoPrincipal;
    private Long idProductoSecundario;
    private String nombreProductoSecundario;
    @DecimalMin(value = "0.00", message = "El precio combo no puede ser negativo")
    private BigDecimal precioCombo;
    private String badgeTexto;
    private String colorBadge;
    private LocalDate fechaInicio;
    private LocalDate fechaFin;
    private Boolean activo;
    private Boolean esSugerenciaHueso;
    private OffsetDateTime fechaCreacion;
}
