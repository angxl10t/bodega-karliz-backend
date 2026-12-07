import 'dart:convert';

import 'package:bodega_mobile/features/catalogo/catalogo_publico_screen.dart';
import 'package:bodega_mobile/features/catalogo/combo_promocion_helper.dart';
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:google_fonts/google_fonts.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUpAll(() {
    GoogleFonts.config.allowRuntimeFetching = false;
  });

  setUp(() {
    SharedPreferences.setMockInitialValues({});
  });

  group('ComboPromocionHelper (lógica de emparejamiento)', () {
    final prod1 = <String, dynamic>{
      'idProducto': 1,
      'nombre': 'Galleta Casino 68g',
      'precioVenta': 2.00,
      'tienePromocion': false,
    };
    final prod2 = <String, dynamic>{
      'idProducto': 2,
      'nombre': 'Cifrut Citrus 500ml',
      'precioVenta': 3.00,
      'tienePromocion': false,
    };
    final combo50 = <String, dynamic>{
      'idPromocion': 10,
      'titulo': 'Combo Lonchera 50% OFF',
      'tipoPromocion': 'PORCENTAJE',
      'alcance': 'COMBO',
      'valorDescuento': 50,
      'idProductoPrincipal': 1,
      'idProductoSecundario': 2,
      'badgeTexto': '🤝 COMBO -50%',
    };
    final productosPorId = <String, Map<String, dynamic>>{
      '1': prod1,
      '2': prod2,
    };

    test(
      'No aplica descuento si solo se lleva 1 producto del combo sin su pareja',
      () {
        final evalSolo1 = ComboPromocionHelper.evaluarCarrito(
          cantidadesPorProducto: const {1: 1},
          productosPorId: productosPorId,
          promociones: [combo50],
        );
        expect(evalSolo1.aplicados, isEmpty);
        expect(evalSolo1.ahorroTotalCombos, equals(0.0));
        expect(evalSolo1.incompletos, hasLength(1));
        expect(evalSolo1.incompletos.first.idProductoFaltante, equals(2));
        expect(evalSolo1.incompletos.first.ahorroPotencialPorPar, equals(2.50));
      },
    );

    test('Activa 50% solo en los pares completos y cobra unidades extra a precio regular', () {
      // 2x Galleta (S/ 4.00) + 1x Cifrut (S/ 3.00) = S/ 7.00 regular.
      // 1 par completo (2.00 + 3.00 = 5.00) -> 50% OFF = ahorro S/ 2.50. Total = S/ 4.50.
      final eval2y1 = ComboPromocionHelper.evaluarCarrito(
        cantidadesPorProducto: const {1: 2, 2: 1},
        productosPorId: productosPorId,
        promociones: [combo50],
      );
      expect(eval2y1.aplicados, hasLength(1));
      expect(eval2y1.aplicados.first.pares, equals(1));
      expect(eval2y1.ahorroTotalCombos, equals(2.50));
      expect(eval2y1.incompletos, hasLength(1));
      expect(eval2y1.incompletos.first.idProductoFaltante, equals(2));
    });

    test('sanitizarProductosDeCombosSueltos limpia descuentos filtrados desde snapshots antiguos', () {
      final rawLegacy = [
        {
          'idProducto': 1,
          'nombre': 'Galleta Casino 68g',
          'precioVenta': 2.00,
          'tienePromocion': true,
          'precioPromocional': 1.00,
          'descuentoPorcentaje': 50,
          'tituloPromocion': 'Combo Lonchera 50% OFF',
          'badgePromocion': '-50%',
        },
        {
          'idProducto': 2,
          'nombre': 'Cifrut Citrus 500ml',
          'precioVenta': 3.00,
          'tienePromocion': false,
        },
      ];
      final sanitized = ComboPromocionHelper.sanitizarProductosDeCombosSueltos(
        rawLegacy,
        [combo50],
      );
      expect(sanitized[0]['tienePromocion'], isFalse);
      expect(sanitized[0]['precioPromocional'], isNull);
      expect(sanitized[0]['enCombo'], isTrue);
      expect(sanitized[1]['enCombo'], isTrue);
    });
  });

  testWidgets(
    'CatalogoPublicoScreen exige emparejar ambos productos para activar el 50% de un Combo',
    (tester) async {
      tester.view.physicalSize = const Size(1080, 1920);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(() {
        tester.view.resetPhysicalSize();
        tester.view.resetDevicePixelRatio();
      });

      final mockClient = MockClient((request) async {
        final data = {
          'esPro': true,
          'mensaje': null,
          'bodega': {
            'idBodega': 1,
            'nombreComercial': 'Bodega Karliz',
            'telefono': '987654321',
            'plan': 'PRO',
            'esPro': true,
          },
          'categorias': ['Galletas', 'Bebidas'],
          'promociones': [
            {
              'idPromocion': 10,
              'titulo': 'Combo Lonchera 50% OFF',
              'descripcion': 'Lleva Galleta + Cifrut emparejados con 50% dto.',
              'tipoPromocion': 'PORCENTAJE',
              'alcance': 'COMBO',
              'valorDescuento': 50,
              'idProductoPrincipal': 1,
              'nombreProductoPrincipal': 'Galleta Casino 68g',
              'idProductoSecundario': 2,
              'nombreProductoSecundario': 'Cifrut Citrus 500ml',
              'badgeTexto': '🤝 COMBO -50%',
              'colorBadge': '#EA580C',
            },
          ],
          'productos': [
            {
              'idProducto': 1,
              'codigo': '1001',
              'nombre': 'Galleta Casino 68g',
              'marca': 'Victoria',
              'precioVenta': 2.00,
              'stockActual': 20.0,
              'categoria': 'Galletas',
              'imagenUrl': '',
              'disponible': true,
              'tienePromocion': false,
              'precioPromocional': null,
              'enCombo': true,
            },
            {
              'idProducto': 2,
              'codigo': '1002',
              'nombre': 'Cifrut Citrus 500ml',
              'marca': 'AJE',
              'precioVenta': 3.00,
              'stockActual': 20.0,
              'categoria': 'Bebidas',
              'imagenUrl': '',
              'disponible': true,
              'tienePromocion': false,
              'precioPromocional': null,
              'enCombo': true,
            },
          ],
        };
        return http.Response(
          jsonEncode(data),
          200,
          headers: {'content-type': 'application/json; charset=utf-8'},
        );
      });

      await tester.pumpWidget(
        MaterialApp(
          home: CatalogoPublicoScreen(
            tiendaSlug: 'bodega-karliz',
            httpClient: mockClient,
          ),
        ),
      );

      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));

      // En grilla ambos muestran precio regular (sin 50% adelantado por separado)
      expect(find.text('S/ 2.00'), findsWidgets);
      expect(find.text('S/ 3.00'), findsWidgets);
      expect(find.text('S/ 1.00'), findsNothing);
      expect(find.text('S/ 1.50'), findsNothing);

      // 1. Agregar SOLO Galleta Casino (S/ 2.00) -> carrito debe marcar S/ 2.00 (NO S/ 1.00)
      await tester.tap(find.byTooltip('Agregar').first);
      await tester.pump();

      expect(find.text('1 producto'), findsOneWidget);
      // Abrir carrito para validar resumen, ausencia de descuento y aviso de pareja
      await tester.tap(find.text('1 producto'));
      await tester.pumpAndSettle();

      expect(find.text('S/ 2.00 c/u'), findsOneWidget);
      expect(
        find.text('¡Completa tu combo para ahorrar S/ 2.50!'),
        findsOneWidget,
      );
      expect(find.text('Agregar pareja (S/ 3.00)'), findsOneWidget);
      expect(find.text('🎁 Ahorro en Promociones:'), findsNothing);

      // 2. Emparejar desde el carrito tocando "Agregar pareja" -> se activa Combo -50% (-S/ 2.50)
      await tester.tap(find.text('Agregar pareja (S/ 3.00)'));
      await tester.pumpAndSettle();

      expect(
        find.text('🤝 Combo activado (1x): Combo Lonchera 50% OFF'),
        findsOneWidget,
      );
      expect(find.text('- S/ 2.50'), findsWidgets);
      expect(find.text('🎁 Ahorro en Promociones:'), findsOneWidget);
      expect(find.text('S/ 2.50'), findsWidgets);
      expect(tester.takeException(), isNull);
    },
  );
}
