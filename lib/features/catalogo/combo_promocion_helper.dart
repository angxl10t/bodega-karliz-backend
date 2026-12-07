import 'dart:math' as math;

/// Resultado de un combo emparejado efectivamente activado en el carrito.
class ComboAplicado {
  final Map<String, dynamic> promo;
  final String titulo;
  final String badge;
  final int idProducto1;
  final int idProducto2;
  final Map<String, dynamic> prod1;
  final Map<String, dynamic> prod2;
  final int pares;
  final double precioRegularPar;
  final double precioComboPar;
  final double ahorroPorPar;
  final double ahorroTotal;

  const ComboAplicado({
    required this.promo,
    required this.titulo,
    required this.badge,
    required this.idProducto1,
    required this.idProducto2,
    required this.prod1,
    required this.prod2,
    required this.pares,
    required this.precioRegularPar,
    required this.precioComboPar,
    required this.ahorroPorPar,
    required this.ahorroTotal,
  });
}

/// Aviso cuando el cliente tiene solo uno de los productos de un combo (o unidades sobrantes sin emparejar).
class ComboIncompleto {
  final Map<String, dynamic> promo;
  final String titulo;
  final String badge;
  final Map<String, dynamic> productoPresente;
  final Map<String, dynamic> productoFaltante;
  final int idProductoFaltante;
  final double precioRegularPar;
  final double precioComboPar;
  final double ahorroPotencialPorPar;

  const ComboIncompleto({
    required this.promo,
    required this.titulo,
    required this.badge,
    required this.productoPresente,
    required this.productoFaltante,
    required this.idProductoFaltante,
    required this.precioRegularPar,
    required this.precioComboPar,
    required this.ahorroPotencialPorPar,
  });
}

class ComboEvaluacionCarrito {
  final List<ComboAplicado> aplicados;
  final List<ComboIncompleto> incompletos;
  final double ahorroTotalCombos;

  const ComboEvaluacionCarrito({
    required this.aplicados,
    required this.incompletos,
    required this.ahorroTotalCombos,
  });
}

/// Motor centralizado de combos emparejados para el catálogo web de CajaYa POS.
/// Garantiza que ningún producto de un combo obtenga descuento por separado si no va con su pareja.
class ComboPromocionHelper {
  static double _round2(double v) => (v * 100.0).roundToDouble() / 100.0;

  static int? toIntOrNull(dynamic val) {
    if (val is int) return val;
    if (val is num) return val.toInt();
    if (val is String) return int.tryParse(val.trim());
    return null;
  }

  static double toDoubleOrZero(dynamic val) {
    if (val is double) return val;
    if (val is num) return val.toDouble();
    if (val is String) {
      return double.tryParse(val.trim().replaceAll(',', '.')) ?? 0.0;
    }
    return 0.0;
  }

  /// Determina si una promoción corresponde a un Combo (requiere 2 productos emparejados).
  static bool esPromocionCombo(Map<String, dynamic> promo) {
    final alcance = (promo['alcance']?.toString() ?? '').trim().toUpperCase();
    final tipo = (promo['tipoPromocion']?.toString() ?? '')
        .trim()
        .toUpperCase();
    if (alcance == 'COMBO' || tipo == 'COMBO' || tipo == 'COMBO_HUESO') {
      return true;
    }
    final id1 = toIntOrNull(promo['idProductoPrincipal']);
    final id2 = toIntOrNull(promo['idProductoSecundario']);
    return id1 != null && id1 > 0 && id2 != null && id2 > 0;
  }

  /// Devuelve el precio efectivo individual (sin aplicar promociones de combo).
  static double precioEfectivoIndividual(Map<String, dynamic> prod) {
    final double regular = toDoubleOrZero(prod['precioVenta']);
    final double promo = toDoubleOrZero(prod['precioPromocional']);
    if (prod['tienePromocion'] == true && promo > 0 && promo < regular) {
      return promo;
    }
    return regular;
  }

  /// Calcula el precio final del par completo de combo dados los precios regulares.
  static double calcularPrecioParCombo({
    required Map<String, dynamic> promo,
    required double regularP1,
    required double regularP2,
  }) {
    final double regularPar = _round2(regularP1 + regularP2);
    if (regularPar <= 0) return 0.0;

    final String tipo = (promo['tipoPromocion']?.toString() ?? '')
        .trim()
        .toUpperCase();
    final double valorDesc = toDoubleOrZero(promo['valorDescuento']);
    final double precioCombo = toDoubleOrZero(promo['precioCombo']);

    double resultado = regularPar;
    if (tipo == 'PORCENTAJE' && valorDesc > 0) {
      resultado = _round2(regularPar * (1.0 - (valorDesc / 100.0)));
    } else if (tipo == 'MONTO_FIJO' && valorDesc > 0) {
      resultado = _round2(regularPar - valorDesc);
      if (resultado < 0.50 && regularPar > 0.50) {
        resultado = 0.50;
      }
    } else if (precioCombo > 0) {
      resultado = math.min(precioCombo, regularPar);
    } else if ((tipo == 'COMBO' || tipo == 'COMBO_HUESO') && valorDesc > 0) {
      resultado = _round2(regularPar * (1.0 - (valorDesc / 100.0)));
    }
    return resultado.clamp(0.0, regularPar);
  }

  /// Descripción corta del beneficio de combo (ej. "-50% llevando el combo" o "Combo a S/ 5.00").
  static String descripcionBeneficioCombo({
    required Map<String, dynamic> promo,
    required double regularP1,
    required double regularP2,
  }) {
    final String tipo = (promo['tipoPromocion']?.toString() ?? '')
        .trim()
        .toUpperCase();
    final double valorDesc = toDoubleOrZero(promo['valorDescuento']);
    final double regularPar = _round2(regularP1 + regularP2);
    final double comboPar = calcularPrecioParCombo(
      promo: promo,
      regularP1: regularP1,
      regularP2: regularP2,
    );
    final double ahorro = _round2(regularPar - comboPar);

    if (tipo == 'PORCENTAJE' && valorDesc > 0) {
      return '-${valorDesc.toStringAsFixed(0)}% llevando ambos (S/ ${comboPar.toStringAsFixed(2)})';
    }
    if (ahorro > 0) {
      return 'Combo a S/ ${comboPar.toStringAsFixed(2)} (ahorras S/ ${ahorro.toStringAsFixed(2)})';
    }
    return promo['titulo']?.toString() ?? 'Promoción en Combo';
  }

  /// Protege también contra snapshots cacheados antiguos donde un combo venía marcado como promo individual.
  static List<Map<String, dynamic>> sanitizarProductosDeCombosSueltos(
    List<Map<String, dynamic>> productos,
    List<Map<String, dynamic>> promociones,
  ) {
    final combos = promociones.where(esPromocionCombo).toList();
    if (combos.isEmpty) return productos;

    final Map<int, Map<String, dynamic>> comboPorProductoId = {};
    final Set<String> titulosCombo = {};
    for (final c in combos) {
      final tit = (c['titulo']?.toString() ?? '').trim();
      if (tit.isNotEmpty) titulosCombo.add(tit);
      final id1 = toIntOrNull(c['idProductoPrincipal']);
      final id2 = toIntOrNull(c['idProductoSecundario']);
      if (id1 != null && id1 > 0) comboPorProductoId.putIfAbsent(id1, () => c);
      if (id2 != null && id2 > 0) comboPorProductoId.putIfAbsent(id2, () => c);
    }

    return productos.map((raw) {
      final prod = Map<String, dynamic>.from(raw);
      final id = toIntOrNull(prod['idProducto']);
      final combo = id != null ? comboPorProductoId[id] : null;
      if (combo != null) {
        prod['enCombo'] = true;
        prod['comboTitulo'] ??= combo['titulo'];
        prod['comboBadge'] ??= combo['badgeTexto'];

        // Si tienePromocion vino heredado de este combo (o de snapshot viejo), quitar el descuento individual
        final String tituloPromo = (prod['tituloPromocion']?.toString() ?? '')
            .trim();
        if (prod['tienePromocion'] == true &&
            (titulosCombo.contains(tituloPromo) || tituloPromo.isEmpty)) {
          prod['tienePromocion'] = false;
          prod['precioPromocional'] = null;
          prod['descuentoPorcentaje'] = 0;
          prod['badgePromocion'] = null;
          prod['colorBadge'] = null;
          prod['tituloPromocion'] = null;
        }
      }
      return prod;
    }).toList();
  }

  /// Retorna la primera promoción de combo activa asociada a un producto.
  static Map<String, dynamic>? buscarComboParaProducto(
    int idProducto,
    List<Map<String, dynamic>> promociones,
  ) {
    for (final p in promociones) {
      if (!esPromocionCombo(p)) continue;
      final id1 = toIntOrNull(p['idProductoPrincipal']);
      final id2 = toIntOrNull(p['idProductoSecundario']);
      if (id1 == idProducto || id2 == idProducto) {
        return p;
      }
    }
    return null;
  }

  /// Retorna el producto pareja dentro del catálogo para un combo dado.
  static Map<String, dynamic>? obtenerProductoPareja(
    int idProducto,
    Map<String, dynamic> combo,
    Map<String, Map<String, dynamic>> productosPorId,
  ) {
    final id1 = toIntOrNull(combo['idProductoPrincipal']);
    final id2 = toIntOrNull(combo['idProductoSecundario']);
    if (id1 == null || id2 == null) return null;
    final int partnerId = (id1 == idProducto) ? id2 : id1;
    return productosPorId['$partnerId'];
  }

  /// Evalúa pares completos de combo en el carrito y detecta combos incompletos (falta su pareja).
  static ComboEvaluacionCarrito evaluarCarrito({
    required Map<int, int> cantidadesPorProducto,
    required Map<String, Map<String, dynamic>> productosPorId,
    required List<Map<String, dynamic>> promociones,
  }) {
    final List<
      ({
        Map<String, dynamic> promo,
        int id1,
        int id2,
        Map<String, dynamic> prod1,
        Map<String, dynamic> prod2,
        double regularPar,
        double comboPar,
        double effPar,
        double ahorroExtraPorPar,
      })
    >
    candidatos = [];

    for (final promo in promociones) {
      if (!esPromocionCombo(promo)) continue;
      final id1 = toIntOrNull(promo['idProductoPrincipal']);
      final id2 = toIntOrNull(promo['idProductoSecundario']);
      if (id1 == null || id2 == null) continue;

      final prod1 = productosPorId['$id1'];
      final prod2 = productosPorId['$id2'];
      if (prod1 == null || prod2 == null) continue;

      final double reg1 = toDoubleOrZero(prod1['precioVenta']);
      final double reg2 = toDoubleOrZero(prod2['precioVenta']);
      final double regPar = _round2(reg1 + reg2);

      final double eff1 = precioEfectivoIndividual(prod1);
      final double eff2 = precioEfectivoIndividual(prod2);
      final double effPar = _round2(eff1 + eff2);

      final double comboPar = calcularPrecioParCombo(
        promo: promo,
        regularP1: reg1,
        regularP2: reg2,
      );
      final double ahorroExtra = _round2(effPar - comboPar);
      if (ahorroExtra > 0) {
        candidatos.add((
          promo: promo,
          id1: id1,
          id2: id2,
          prod1: prod1,
          prod2: prod2,
          regularPar: regPar,
          comboPar: comboPar,
          effPar: effPar,
          ahorroExtraPorPar: ahorroExtra,
        ));
      }
    }

    // Priorizar el mayor ahorro por par para optimizar el beneficio del cliente sin duplicar descuentos
    candidatos.sort(
      (a, b) => b.ahorroExtraPorPar.compareTo(a.ahorroExtraPorPar),
    );

    final Map<int, int> disponibles = Map<int, int>.from(cantidadesPorProducto);
    final List<ComboAplicado> aplicados = [];
    double ahorroTotal = 0.0;

    for (final cand in candidatos) {
      final int q1 = disponibles[cand.id1] ?? 0;
      final int q2 = disponibles[cand.id2] ?? 0;
      final int pares = (cand.id1 == cand.id2) ? (q1 ~/ 2) : math.min(q1, q2);
      if (pares <= 0) continue;

      final double ahorroCombo = _round2(cand.ahorroExtraPorPar * pares);
      ahorroTotal = _round2(ahorroTotal + ahorroCombo);

      if (cand.id1 == cand.id2) {
        disponibles[cand.id1] = q1 - (pares * 2);
      } else {
        disponibles[cand.id1] = q1 - pares;
        disponibles[cand.id2] = q2 - pares;
      }

      aplicados.add(
        ComboAplicado(
          promo: cand.promo,
          titulo: cand.promo['titulo']?.toString() ?? 'Combo Especial',
          badge: cand.promo['badgeTexto']?.toString() ?? '🤝 COMBO',
          idProducto1: cand.id1,
          idProducto2: cand.id2,
          prod1: cand.prod1,
          prod2: cand.prod2,
          pares: pares,
          precioRegularPar: cand.regularPar,
          precioComboPar: cand.comboPar,
          ahorroPorPar: cand.ahorroExtraPorPar,
          ahorroTotal: ahorroCombo,
        ),
      );
    }

    final List<ComboIncompleto> incompletos = [];
    final Set<int> productosSugeridos = {};

    for (final cand in candidatos) {
      final int q1 = disponibles[cand.id1] ?? 0;
      final int q2 = disponibles[cand.id2] ?? 0;
      if (cand.id1 == cand.id2) {
        if (q1 == 1 && productosSugeridos.add(cand.id2)) {
          incompletos.add(
            ComboIncompleto(
              promo: cand.promo,
              titulo: cand.promo['titulo']?.toString() ?? 'Combo Especial',
              badge: cand.promo['badgeTexto']?.toString() ?? '🤝 COMBO',
              productoPresente: cand.prod1,
              productoFaltante: cand.prod2,
              idProductoFaltante: cand.id2,
              precioRegularPar: cand.regularPar,
              precioComboPar: cand.comboPar,
              ahorroPotencialPorPar: cand.ahorroExtraPorPar,
            ),
          );
        }
        continue;
      }

      if (q1 > 0 && q2 == 0 && productosSugeridos.add(cand.id2)) {
        incompletos.add(
          ComboIncompleto(
            promo: cand.promo,
            titulo: cand.promo['titulo']?.toString() ?? 'Combo Especial',
            badge: cand.promo['badgeTexto']?.toString() ?? '🤝 COMBO',
            productoPresente: cand.prod1,
            productoFaltante: cand.prod2,
            idProductoFaltante: cand.id2,
            precioRegularPar: cand.regularPar,
            precioComboPar: cand.comboPar,
            ahorroPotencialPorPar: cand.ahorroExtraPorPar,
          ),
        );
      } else if (q2 > 0 && q1 == 0 && productosSugeridos.add(cand.id1)) {
        incompletos.add(
          ComboIncompleto(
            promo: cand.promo,
            titulo: cand.promo['titulo']?.toString() ?? 'Combo Especial',
            badge: cand.promo['badgeTexto']?.toString() ?? '🤝 COMBO',
            productoPresente: cand.prod2,
            productoFaltante: cand.prod1,
            idProductoFaltante: cand.id1,
            precioRegularPar: cand.regularPar,
            precioComboPar: cand.comboPar,
            ahorroPotencialPorPar: cand.ahorroExtraPorPar,
          ),
        );
      }
    }

    return ComboEvaluacionCarrito(
      aplicados: aplicados,
      incompletos: incompletos,
      ahorroTotalCombos: ahorroTotal,
    );
  }
}
