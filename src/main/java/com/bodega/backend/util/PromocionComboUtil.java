package com.bodega.backend.util;

import com.bodega.backend.entity.Producto;
import com.bodega.backend.entity.Promocion;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

/**
 * Reglas centralizadas para evaluar promociones individuales y promociones de Combo emparejado.
 * Garantiza que un Combo únicamente active su descuento cuando ambos productos emparejados están presentes.
 */
public final class PromocionComboUtil {

    private PromocionComboUtil() {}

    /**
     * Determina si una promoción corresponde a un Combo (emparejamiento obligatorio de 2 productos)
     * y por lo tanto NO debe descontar ninguno de los productos por separado.
     */
    public static boolean esPromocionCombo(Promocion promo) {
        if (promo == null) return false;
        if ("COMBO".equalsIgnoreCase(promo.getAlcance())) return true;
        if ("COMBO".equalsIgnoreCase(promo.getTipoPromocion())
                || "COMBO_HUESO".equalsIgnoreCase(promo.getTipoPromocion())) {
            return true;
        }
        return promo.getIdProductoPrincipal() != null && promo.getIdProductoSecundario() != null;
    }

    /**
     * Evalúa si un producto aplica a una promoción INDIVIDUAL (excluye promociones de combo).
     */
    public static Promocion buscarPromocionIndividualAplicable(Producto p, String categoriaNombre, List<Promocion> promocionesActivas) {
        if (p == null || promocionesActivas == null || promocionesActivas.isEmpty()) {
            return null;
        }
        String catNorm = categoriaNombre != null ? categoriaNombre.trim() : "General";

        for (Promocion promo : promocionesActivas) {
            if (promo == null || esPromocionCombo(promo)) {
                continue;
            }
            if ("PRODUCTO".equalsIgnoreCase(promo.getAlcance()) && promo.getIdProductoPrincipal() != null) {
                if (promo.getIdProductoPrincipal().equals(p.getIdProducto())) {
                    return promo;
                }
            } else if ("MARCA".equalsIgnoreCase(promo.getAlcance()) && promo.getMarcaObjetivo() != null) {
                if (MarcaDetectorUtil.coincideMarca(promo.getMarcaObjetivo(), p.getMarca(), p.getNombre())) {
                    return promo;
                }
            } else if ("CATEGORIA".equalsIgnoreCase(promo.getAlcance()) && promo.getCategoriaObjetivo() != null) {
                if (promo.getCategoriaObjetivo().trim().equalsIgnoreCase(catNorm)) {
                    return promo;
                }
            }
        }
        return null;
    }

    /**
     * Busca el primer combo activo donde participe el producto dado (solo informativo, sin rebajar su precio individual).
     */
    public static Promocion buscarComboInformativoParaProducto(Long idProducto, List<Promocion> promocionesActivas) {
        if (idProducto == null || promocionesActivas == null) return null;
        for (Promocion promo : promocionesActivas) {
            if (!esPromocionCombo(promo)) continue;
            if (idProducto.equals(promo.getIdProductoPrincipal())
                    || idProducto.equals(promo.getIdProductoSecundario())) {
                return promo;
            }
        }
        return null;
    }

    /**
     * Calcula el precio promocional unitario para una promoción individual (no combo).
     */
    public static BigDecimal calcularPrecioPromocionalIndividual(BigDecimal precioOriginal, Promocion promo) {
        if (precioOriginal == null || promo == null || esPromocionCombo(promo)) {
            return precioOriginal;
        }
        BigDecimal precioPromo = precioOriginal;
        if ("PORCENTAJE".equalsIgnoreCase(promo.getTipoPromocion()) && promo.getValorDescuento() != null) {
            BigDecimal factor = BigDecimal.ONE.subtract(
                    promo.getValorDescuento().divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP)
            );
            precioPromo = precioOriginal.multiply(factor).setScale(2, RoundingMode.HALF_UP);
        } else if ("MONTO_FIJO".equalsIgnoreCase(promo.getTipoPromocion()) && promo.getValorDescuento() != null) {
            precioPromo = precioOriginal.subtract(promo.getValorDescuento()).setScale(2, RoundingMode.HALF_UP);
            if (precioPromo.compareTo(new BigDecimal("0.50")) < 0) {
                precioPromo = new BigDecimal("0.50");
            }
        } else if ("DOS_POR_UNO".equalsIgnoreCase(promo.getTipoPromocion())) {
            precioPromo = precioOriginal.divide(new BigDecimal("2"), 2, RoundingMode.HALF_UP);
        } else if ("TRES_POR_DOS".equalsIgnoreCase(promo.getTipoPromocion())) {
            precioPromo = precioOriginal.multiply(new BigDecimal("2")).divide(new BigDecimal("3"), 2, RoundingMode.HALF_UP);
        }
        return precioPromo.max(BigDecimal.ZERO);
    }

    /**
     * Calcula el ahorro total máximo legítimo de un pedido web considerando tanto promociones individuales
     * como combos emparejados (estos últimos requieren cantidades emparejadas de ambos productos).
     */
    public static BigDecimal calcularAhorroMaximoPedido(
            Map<Long, Producto> productosPorId,
            Map<Long, Integer> cantidadesEnterasPorProducto,
            List<Promocion> promocionesActivas
    ) {
        if (productosPorId == null || cantidadesEnterasPorProducto == null || promocionesActivas == null) {
            return BigDecimal.ZERO;
        }

        BigDecimal ahorroIndividualTotal = BigDecimal.ZERO;
        Map<Long, BigDecimal> precioEfectivoSinCombo = new HashMap<>();

        for (Map.Entry<Long, Integer> entry : cantidadesEnterasPorProducto.entrySet()) {
            Long idProd = entry.getKey();
            int qty = entry.getValue() != null ? entry.getValue() : 0;
            if (qty <= 0) continue;
            Producto prod = productosPorId.get(idProd);
            if (prod == null || prod.getPrecioVenta() == null) continue;

            BigDecimal regular = prod.getPrecioVenta().setScale(2, RoundingMode.HALF_UP);
            String cat = prod.getCategoria() != null ? prod.getCategoria().getNombre() : "General";
            Promocion promoInd = buscarPromocionIndividualAplicable(prod, cat, promocionesActivas);
            BigDecimal efectivo = promoInd != null ? calcularPrecioPromocionalIndividual(regular, promoInd) : regular;
            if (efectivo.compareTo(regular) > 0) efectivo = regular;

            precioEfectivoSinCombo.put(idProd, efectivo);
            BigDecimal ahorroUnit = regular.subtract(efectivo).max(BigDecimal.ZERO);
            ahorroIndividualTotal = ahorroIndividualTotal.add(ahorroUnit.multiply(BigDecimal.valueOf(qty)));
        }

        // Ordenar combos de mayor ahorro por par a menor para no duplicar beneficios sobre la misma unidad
        record ComboCandidato(Promocion promo, BigDecimal ahorroExtraPorPar, Long id1, Long id2) {}
        List<ComboCandidato> candidatos = new ArrayList<>();

        for (Promocion promo : promocionesActivas) {
            if (!esPromocionCombo(promo)) continue;
            Long id1 = promo.getIdProductoPrincipal();
            Long id2 = promo.getIdProductoSecundario();
            if (id1 == null || id2 == null) continue;

            Producto p1 = productosPorId.get(id1);
            Producto p2 = productosPorId.get(id2);
            if (p1 == null || p2 == null || p1.getPrecioVenta() == null || p2.getPrecioVenta() == null) continue;

            BigDecimal reg1 = p1.getPrecioVenta().setScale(2, RoundingMode.HALF_UP);
            BigDecimal reg2 = p2.getPrecioVenta().setScale(2, RoundingMode.HALF_UP);
            BigDecimal regPar = reg1.add(reg2);

            BigDecimal eff1 = precioEfectivoSinCombo.getOrDefault(id1, reg1);
            BigDecimal eff2 = precioEfectivoSinCombo.getOrDefault(id2, reg2);
            BigDecimal effPar = eff1.add(eff2);

            BigDecimal precioParCombo = calcularPrecioParCombo(promo, regPar);
            BigDecimal ahorroExtra = effPar.subtract(precioParCombo).setScale(2, RoundingMode.HALF_UP);
            if (ahorroExtra.compareTo(BigDecimal.ZERO) > 0) {
                candidatos.add(new ComboCandidato(promo, ahorroExtra, id1, id2));
            }
        }

        candidatos.sort((a, b) -> b.ahorroExtraPorPar().compareTo(a.ahorroExtraPorPar()));

        Map<Long, Integer> disponibles = new HashMap<>(cantidadesEnterasPorProducto);
        BigDecimal ahorroCombosTotal = BigDecimal.ZERO;

        for (ComboCandidato cand : candidatos) {
            int q1 = disponibles.getOrDefault(cand.id1(), 0);
            int q2 = disponibles.getOrDefault(cand.id2(), 0);
            int pares = cand.id1().equals(cand.id2()) ? (q1 / 2) : Math.min(q1, q2);
            if (pares <= 0) continue;

            ahorroCombosTotal = ahorroCombosTotal.add(cand.ahorroExtraPorPar().multiply(BigDecimal.valueOf(pares)));
            if (cand.id1().equals(cand.id2())) {
                disponibles.put(cand.id1(), q1 - (pares * 2));
            } else {
                disponibles.put(cand.id1(), q1 - pares);
                disponibles.put(cand.id2(), q2 - pares);
            }
        }

        return ahorroIndividualTotal.add(ahorroCombosTotal).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal calcularPrecioParCombo(Promocion promo, BigDecimal regularPar) {
        if (promo == null || regularPar == null) return regularPar != null ? regularPar : BigDecimal.ZERO;
        BigDecimal resultado = regularPar;
        String tipo = promo.getTipoPromocion() != null ? promo.getTipoPromocion().trim().toUpperCase() : "";

        if ("PORCENTAJE".equals(tipo) && promo.getValorDescuento() != null && promo.getValorDescuento().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal factor = BigDecimal.ONE.subtract(
                    promo.getValorDescuento().divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP)
            );
            resultado = regularPar.multiply(factor).setScale(2, RoundingMode.HALF_UP);
        } else if ("MONTO_FIJO".equals(tipo) && promo.getValorDescuento() != null && promo.getValorDescuento().compareTo(BigDecimal.ZERO) > 0) {
            resultado = regularPar.subtract(promo.getValorDescuento()).setScale(2, RoundingMode.HALF_UP);
            if (resultado.compareTo(new BigDecimal("0.50")) < 0 && regularPar.compareTo(new BigDecimal("0.50")) > 0) {
                resultado = new BigDecimal("0.50");
            }
        } else if (promo.getPrecioCombo() != null && promo.getPrecioCombo().compareTo(BigDecimal.ZERO) > 0) {
            resultado = promo.getPrecioCombo().setScale(2, RoundingMode.HALF_UP).min(regularPar);
        } else if (("COMBO".equals(tipo) || "COMBO_HUESO".equals(tipo))
                && promo.getValorDescuento() != null && promo.getValorDescuento().compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal factor = BigDecimal.ONE.subtract(
                    promo.getValorDescuento().divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP)
            );
            resultado = regularPar.multiply(factor).setScale(2, RoundingMode.HALF_UP);
        }
        return resultado.max(BigDecimal.ZERO).min(regularPar);
    }
}
