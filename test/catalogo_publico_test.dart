import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:bodega_mobile/core/widgets/product_image_widget.dart';
import 'package:bodega_mobile/features/catalogo/catalogo_publico_screen.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets(
    'CatalogoPublicoScreen renders store catalog and products when Bodega has Plan PRO',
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
            'direccion': 'Av. Principal 123',
            'lemaComercial': 'Tu bodega de confianza',
            'plan': 'PRO',
            'esPro': true,
          },
          'categorias': ['Bebidas', 'Abarrotes'],
          'productos': [
            {
              'idProducto': 101,
              'codigo': '7750106001',
              'nombre': 'Inca Kola 500ml',
              'marca': 'Inca Kola',
              'precioVenta': 3.50,
              'stockActual': 10.0,
              'categoria': 'Bebidas',
              'imagenUrl': '',
              'disponible': true,
            },
            {
              'idProducto': 102,
              'codigo': '7750106002',
              'nombre': 'Arroz Costeño 1kg',
              'marca': 'Costeño',
              'precioVenta': 4.80,
              'stockActual': 25.0,
              'categoria': 'Abarrotes',
              'imagenUrl': '',
              'disponible': true,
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

      expect(find.text('Bodega Karliz'), findsWidgets);
      expect(find.text('Inca Kola 500ml'), findsOneWidget);
      expect(find.text('Arroz Costeño 1kg'), findsOneWidget);
      expect(find.text('S/ 3.50'), findsOneWidget);
      expect(find.text('S/ 4.80'), findsOneWidget);
      expect(find.text('PRO ONLINE'), findsOneWidget);

      // Tap floating Quick-Add "Agregar" on first item
      final agregarBtn = find.byTooltip('Agregar').first;
      await tester.tap(agregarBtn);
      await tester.pump();

      // Floating bar appears with 1 product and WhatsApp button
      expect(find.text('1 producto'), findsOneWidget);
      expect(find.text('S/ 3.50'), findsWidgets);
      expect(find.text('Pedir por WhatsApp'), findsOneWidget);
    },
  );

  testWidgets(
    'CatalogoPublicoScreen renders PRO required lock screen when Bodega is not PRO',
    (tester) async {
      final mockClient = MockClient((request) async {
        final data = {
          'esPro': false,
          'mensaje': 'El catálogo online está disponible exclusivamente para tiendas con Suscripción PRO.',
          'bodega': {
            'idBodega': 2,
            'nombreComercial': 'Bodega Don Pepe',
            'telefono': '911222333',
            'direccion': 'Jr. Los Álamos 456',
            'plan': 'BASICO',
            'esPro': false,
          },
          'categorias': [],
          'productos': [],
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
            tiendaSlug: 'bodega-don-pepe',
            httpClient: mockClient,
          ),
        ),
      );

      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));

      expect(find.text('Bodega Don Pepe'), findsWidgets);
      expect(find.text('SUSCRIPCIÓN PRO REQUERIDA'), findsOneWidget);
      expect(find.text('Inca Kola 500ml'), findsNothing);
    },
  );

  testWidgets(
    'CatalogoPublicoScreen adapts properly for Tablet Portrait (800x1280)',
    (tester) async {
      tester.view.physicalSize = const Size(800, 1280);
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
          'categorias': ['Bebidas'],
          'productos': [
            {
              'idProducto': 101,
              'nombre': 'Inca Kola 500ml',
              'precioVenta': 3.50,
              'categoria': 'Bebidas',
              'imagenUrl': '',
              'disponible': true,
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

      expect(find.text('Inca Kola 500ml'), findsOneWidget);
      expect(find.text('S/ 3.50'), findsOneWidget);
    },
  );

  testWidgets(
    'CatalogoPublicoScreen adapts properly for Tablet Landscape (1280x800)',
    (tester) async {
      tester.view.physicalSize = const Size(1280, 800);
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
          'categorias': ['Bebidas'],
          'productos': [
            {
              'idProducto': 101,
              'nombre': 'Inca Kola 500ml',
              'precioVenta': 3.50,
              'categoria': 'Bebidas',
              'imagenUrl': '',
              'disponible': true,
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

      expect(find.text('Inca Kola 500ml'), findsOneWidget);
      expect(find.text('S/ 3.50'), findsOneWidget);
    },
  );

  testWidgets(
    'CatalogoPublicoScreen adapts properly for Mobile Landscape (844x390)',
    (tester) async {
      tester.view.physicalSize = const Size(844, 390);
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
          'categorias': ['Bebidas'],
          'productos': [
            {
              'idProducto': 101,
              'nombre': 'Inca Kola 500ml',
              'precioVenta': 3.50,
              'categoria': 'Bebidas',
              'imagenUrl': '',
              'disponible': true,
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

      expect(find.text('Inca Kola 500ml'), findsOneWidget);
      expect(find.text('S/ 3.50'), findsOneWidget);
    },
  );

  group('Secondary Promotional Color Tests', () {
    test(
      'Cobalt brand produces warm coral/orange secondary promotional color',
      () {
        const primary = Color(0xFF2563EB); // Cobalto FinTech
        final promoColor =
            CatalogoPublicoScreen.generarColorSecundarioPromocion(primary);
        expect(promoColor, equals(const Color(0xFFEA580C)));
      },
    );

    test('Green & Emerald brands produce vibrant Ruby/Crimson secondary promotional color (never green-on-green)', () {
      const verdeRetail = Color(0xFF059669);
      const esmeralda = Color(0xFF0D9488);
      expect(
        CatalogoPublicoScreen.generarColorSecundarioPromocion(verdeRetail),
        equals(const Color(0xFFE11D48)),
      );
      expect(
        CatalogoPublicoScreen.generarColorSecundarioPromocion(esmeralda),
        equals(const Color(0xFFE11D48)),
      );
    });

    test('Ruby brand produces warm Golden Amber secondary promotional color (avoids green clash)', () {
      const rubi = Color(0xFFE11D48);
      expect(
        CatalogoPublicoScreen.generarColorSecundarioPromocion(rubi),
        equals(const Color(0xFFD97706)),
      );
    });

    test(
      'Violet brand produces warm electric Amber secondary promotional color',
      () {
        const violeta = Color(0xFF7C3AED);
        expect(
          CatalogoPublicoScreen.generarColorSecundarioPromocion(violeta),
          equals(const Color(0xFFF59E0B)),
        );
      },
    );

    test(
      'Custom green hue via HSV fallback never outputs green for promotions',
      () {
        const customGreen = Color(0xFF22C55E); // Green 500
        final promoColor =
            CatalogoPublicoScreen.generarColorSecundarioPromocion(customGreen);
        expect(promoColor, equals(const Color(0xFFE11D48)));
      },
    );

    testWidgets(
      'Promotional pricing hierarchy renders base price with strikethrough and promo hero price with savings badge',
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
              'idBodega': 99,
              'nombreComercial': 'Bodega Ofertas',
              'telefono': '999888777',
              'plan': 'PRO',
              'esPro': true,
              'colorMarca': '#2563EB',
            },
            'categorias': ['Bebidas'],
            'productos': [
              {
                'idProducto': 901,
                'nombre': 'Six Pack Cerveza Pilsen',
                'precioVenta': 25.00,
                'precioPromocional': 20.00,
                'tienePromocion': true,
                'tituloPromocion': 'Promo Fin de Semana',
                'badgePromocion': '🔥 20% OFF',
                'categoria': 'Bebidas',
                'imagenUrl': '',
                'disponible': true,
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
              tiendaSlug: 'bodega-ofertas',
              httpClient: mockClient,
            ),
          ),
        );

        await tester.pump();
        await tester.pump(const Duration(milliseconds: 500));

        // Verifies the promotional hero price is shown
        expect(find.text('S/ 20.00'), findsOneWidget);
        // Verifies the crossed out regular base price is shown
        expect(find.text('S/ 25.00'), findsOneWidget);
        // Verifies the discount percentage pill (-20%) is rendered
        expect(find.text('-20%'), findsOneWidget);
      },
    );

    testWidgets(
      'CatalogoPublicoScreen adapts UI for POLLERIA (Carta Digital, Platos, Ítems)',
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
            'giroNegocio': 'POLLERIA',
            'bodega': {
              'idBodega': 5,
              'nombreComercial': 'Pollería El Rey Brasa',
              'telefono': '987111222',
              'direccion': 'Av. Los Próceres 789',
              'lemaComercial': 'El mejor pollo a la leña de Lima',
              'plan': 'PRO',
              'esPro': true,
              'giroNegocio': 'POLLERIA',
              'deliveryActivo': true,
            },
            'categorias': ['Brasas', 'Guarniciones', 'Bebidas'],
            'productos': [
              {
                'idProducto': 501,
                'codigo': 'POL-01',
                'nombre': '1 Pollo a la Brasa + Papas + Ensalada',
                'precioVenta': 65.00,
                'stockActual': 50.0,
                'categoria': 'Brasas',
                'imagenUrl': '',
                'disponible': true,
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
              tiendaSlug: 'polleria-el-rey-brasa',
              httpClient: mockClient,
            ),
          ),
        );

        await tester.pump();
        await tester.pump(const Duration(milliseconds: 500));

        expect(find.text('Pollería El Rey Brasa'), findsWidgets);
        expect(find.text('Carta Digital Pollería'), findsOneWidget);
        expect(find.text('POLLERÍA PRO'), findsOneWidget);
        expect(
          find.text('1 Pollo a la Brasa + Papas + Ensalada'),
          findsOneWidget,
        );
        expect(find.text('S/ 65.00'), findsOneWidget);
        expect(find.text('Carta'), findsOneWidget);

        // Tap "Agregar"
        final agregarBtn = find.text('Agregar').first;
        await tester.tap(agregarBtn);
        await tester.pump();

        // Floating bar shows item count adapted for gastronomy
        expect(find.text('1 ítem'), findsOneWidget);
        expect(find.text('Pedir por WhatsApp'), findsOneWidget);
      },
    );

    testWidgets(
      'CatalogoPublicoScreen places Platos Principales prominently first over sodas and cremas',
      (tester) async {
        tester.view.physicalSize = const Size(1080, 1920);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        // Simular backend retornando bebidas y cremas antes que los platos
        final mockClient = MockClient((request) async {
          final data = {
            'esPro': true,
            'mensaje': null,
            'giroNegocio': 'POLLERIA',
            'bodega': {
              'idBodega': 9,
              'nombreComercial': 'La Leña & Brasa Express',
              'telefono': '987000111',
              'direccion': 'Av. Grau 456',
              'lemaComercial': 'Sabor a leña de verdad',
              'plan': 'PRO',
              'esPro': true,
              'giroNegocio': 'POLLERIA',
              'deliveryActivo': true,
            },
            'categorias': [
              'Bebidas y Gaseosas',
              'Salsas y Cremas',
              'Brasas y Pollos',
              'Guarniciones',
            ],
            'productos': [
              {
                'idProducto': 901,
                'codigo': 'BEB-01',
                'nombre': 'Inca Kola 500ml',
                'precioVenta': 5.00,
                'stockActual': 100.0,
                'categoria': 'Bebidas y Gaseosas',
                'imagenUrl': '',
                'disponible': true,
              },
              {
                'idProducto': 902,
                'codigo': 'SAL-01',
                'nombre': 'Porción de Crema de Ají Pollero Extra',
                'precioVenta': 3.00,
                'stockActual': 100.0,
                'categoria': 'Salsas y Cremas',
                'imagenUrl': '',
                'disponible': true,
              },
              {
                'idProducto': 903,
                'codigo': 'POL-01',
                'nombre': '1 Pollo Entero a la Brasa con Papas y Ensalada',
                'precioVenta': 68.00,
                'stockActual': 50.0,
                'categoria': 'Brasas y Pollos',
                'imagenUrl': '',
                'disponible': true,
              },
              {
                'idProducto': 904,
                'codigo': 'GUA-01',
                'nombre': 'Porción de Papas Fritas Amarillas',
                'precioVenta': 12.00,
                'stockActual': 80.0,
                'categoria': 'Guarniciones',
                'imagenUrl': '',
                'disponible': true,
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
              tiendaSlug: 'la-lena-brasa-express',
              httpClient: mockClient,
            ),
          ),
        );

        await tester.pump();
        await tester.pump(const Duration(milliseconds: 500));

        // El header de Platos Principales con badge PRINCIPAL debe estar renderizado
        expect(find.text('🔥 Brasas & Platos Principales'), findsOneWidget);
        expect(find.text('PRINCIPAL'), findsOneWidget);

        // El plato principal estrella está presente
        expect(
          find.text('1 Pollo Entero a la Brasa con Papas y Ensalada'),
          findsOneWidget,
        );

        // Verificar que en la pantalla el Plato Principal está posicionado ANTES que la gaseosa
        final topPlato = tester
            .getTopLeft(
              find.text('1 Pollo Entero a la Brasa con Papas y Ensalada'),
            )
            .dy;
        final topGaseosa = tester.getTopLeft(find.text('Inca Kola 500ml')).dy;

        expect(topPlato, lessThan(topGaseosa));
      },
    );

    testWidgets(
      'CatalogoPublicoScreen responsive Tablet (768x1024 & 1024x768) y Móvil (390x844) sin duplicados ni recorte pequeño de imagen',
      (tester) async {
        final mockClient = MockClient((request) async {
          final data = {
            'esPro': true,
            'bodega': {
              'idBodega': 1,
              'nombreComercial': 'Bodega Karliz',
              'telefono': '987654321',
              'direccion': 'Av. Principal 123',
              'lemaComercial': 'Tu bodega de confianza',
              'plan': 'PRO',
              'esPro': true,
            },
            'categorias': [
              'Gaseosas y Bebidas',
              'Bebidas Refrescantes',
              'Golosinas y Chocolates',
            ],
            'productos': List.generate(8, (i) {
              return {
                'idProducto': 500 + i,
                'codigo': '77501150103$i',
                'nombre': 'Galleta Casino Presentación Especial ${i + 1}',
                'marca': 'Victoria',
                'precioVenta': 1.20 + i,
                'stockActual': 18.0,
                'categoria': i.isEven
                    ? 'Golosinas y Chocolates'
                    : 'Gaseosas y Bebidas',
                'imagenUrl': '',
                'disponible': true,
              };
            }),
          };
          return http.Response(
            jsonEncode(data),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        });

        Future<void> pumpViewport(Size size) async {
          tester.view.physicalSize = size;
          tester.view.devicePixelRatio = 1.0;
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
        }

        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        // 1. Tablet Vertical (768x1024): 3 columnas y sin chip "Gaseosas" duplicado
        await pumpViewport(const Size(768, 1024));
        final sliverGrid768 = tester.widget<SliverGrid>(
          find.byType(SliverGrid),
        );
        final delegate768 =
            sliverGrid768.gridDelegate
                as SliverGridDelegateWithFixedCrossAxisCount;
        expect(delegate768.crossAxisCount, equals(3));
        expect(find.text('Gaseosas'), findsOneWidget);
        final firstImg768 = tester.widget<ProductImageWidget>(
          find.byType(ProductImageWidget).first,
        );
        expect(firstImg768.size, greaterThanOrEqualTo(120.0));

        // 2. Tablet Horizontal (1024x768): 4 columnas
        await pumpViewport(const Size(1024, 768));
        final sliverGrid1024 = tester.widget<SliverGrid>(
          find.byType(SliverGrid),
        );
        final delegate1024 =
            sliverGrid1024.gridDelegate
                as SliverGridDelegateWithFixedCrossAxisCount;
        expect(delegate1024.crossAxisCount, equals(4));

        // 3. Móvil Vertical (390x844): 2 columnas e imagen protagonista >= 110px
        await pumpViewport(const Size(390, 844));
        final sliverGrid390 = tester.widget<SliverGrid>(
          find.byType(SliverGrid),
        );
        final delegate390 =
            sliverGrid390.gridDelegate
                as SliverGridDelegateWithFixedCrossAxisCount;
        expect(delegate390.crossAxisCount, equals(2));
        final firstImg390 = tester.widget<ProductImageWidget>(
          find
              .descendant(
                of: find.byType(SliverGrid),
                matching: find.byType(ProductImageWidget),
              )
              .first,
        );
        expect(firstImg390.size, greaterThanOrEqualTo(110.0));
      },
    );

    testWidgets(
      'Cards con promoción, retornable y título de 2 líneas mantienen exactamente la misma proporción de imagen en Móvil (360x640 y 390x844)',
      (tester) async {
        final mockResponse = jsonEncode({
          'bodega': {
            'idBodega': 3,
            'nombreComercial': 'Bodega KARLIZ',
            'plan': 'PRO',
            'esPro': true,
          },
          'esPro': true,
          'totalProductos': 2,
          'totalPromociones': 1,
          'promociones': [
            {
              'idPromocion': 1,
              'titulo': '¡Lleva 3 Paga 2 en Snacks!',
              'descripcion':
                  'Por la compra de 3 unidades pagas solo 2 en todo snacks.',
              'tipoPromocion': '3X2',
              'valorDescuento': 33.0,
              'badgeTexto': '3x2',
              'colorBadge': '#EF4444',
            },
          ],
          'categorias': ['Snacks y Piqueos', 'Bebidas Alcohólicas'],
          'productos': [
            {
              'idProducto': 1,
              'nombre': 'Doritos 45g',
              'categoria': 'Snacks y Piqueos',
              'marca': 'General',
              'precioVenta': 1.80,
              'stockActual': 20.0,
              'imagenUrl': 'packshots/doritos_queso_45g.png',
              'disponible': true,
              'tienePromocion': false,
              'esRetornable': false,
            },
            {
              'idProducto': 2,
              'nombre':
                  'Whisky Johnnie Walker Red Label 750ml Botella Retornable',
              'categoria': 'Bebidas Alcohólicas',
              'marca': 'Johnnie Walker',
              'precioVenta': 58.00,
              'precioPromocional': 49.30,
              'descuentoPorcentaje': 15,
              'tienePromocion': true,
              'badgePromocion': '⭐ COMBO -15%',
              'colorBadge': '#8B5CF6',
              'esRetornable': true,
              'stockActual': 10.0,
              'imagenUrl': 'packshots/whisky_johnnie_walker.png',
              'disponible': true,
            },
          ],
        });

        final client = MockClient((req) async {
          return http.Response(
            mockResponse,
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        });

        for (final viewport in [const Size(360, 640), const Size(390, 844)]) {
          tester.view.physicalSize = viewport;
          tester.view.devicePixelRatio = 1.0;
          addTearDown(() {
            tester.view.resetPhysicalSize();
            tester.view.resetDevicePixelRatio();
          });

          await tester.pumpWidget(
            MaterialApp(
              home: CatalogoPublicoScreen(
                tiendaSlug: 'bodega-karliz',
                httpClient: client,
              ),
            ),
          );
          await tester.pumpAndSettle();

          // Ningún overflow en viewport móvil antes y después de desplazarse al grid
          expect(tester.takeException(), isNull);
          await tester.drag(
            find.byType(CustomScrollView),
            const Offset(0, -180),
          );
          await tester.pumpAndSettle();
          expect(tester.takeException(), isNull);

          final imgs = tester
              .widgetList<ProductImageWidget>(find.byType(ProductImageWidget))
              .toList();
          expect(imgs.length, equals(2));

          // Mismo tamaño exacto de imagen y misma posición vertical entre card normal y card promo+retornable+2 líneas
          expect(imgs[0].size, closeTo(imgs[1].size, 0.5));
          final rect0 = tester.getRect(find.byType(ProductImageWidget).at(0));
          final rect1 = tester.getRect(find.byType(ProductImageWidget).at(1));
          expect(rect0.top, closeTo(rect1.top, 0.5));
          expect(rect0.height, closeTo(rect1.height, 0.5));

          // Los botones Quick-Add flotantes de ambas tarjetas también quedan alineados exactamente al mismo Y
          final btn0 = tester.getRect(find.byTooltip('Agregar').at(0));
          final btn1 = tester.getRect(find.byTooltip('Agregar').at(1));
          expect(btn0.top, closeTo(btn1.top, 0.5));
          expect(btn0.height, closeTo(btn1.height, 0.5));
        }
      },
    );

    testWidgets(
      'Opción A Desktop (1280x800) muestra vitrina horizontal "Lo más pedido" y Canasta en Vivo lateral',
      (tester) async {
        tester.view.physicalSize = const Size(1280, 800);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        final prods = List.generate(
          8,
          (i) => {
            'idProducto': i + 1,
            'nombre': i == 0
                ? 'Coca Cola Sabor Original 500ml'
                : 'Galleta Casino Sabor ${i + 1}',
            'categoria': i == 0
                ? 'Gaseosas y Bebidas'
                : 'Golosinas y Chocolates',
            'marca': i == 0 ? 'Coca Cola' : 'Victoria',
            'precioVenta': i == 0 ? 3.00 : 1.20,
            'precioPromocional': i == 0 ? 2.25 : null,
            'tienePromocion': i == 0,
            'badgePromocion': i == 0 ? '-25%' : null,
            'colorBadge': i == 0 ? '#EF4444' : null,
            'stockActual': 20.0,
            'imagenUrl': '',
            'disponible': true,
          },
        );

        final client = MockClient((req) async {
          return http.Response(
            jsonEncode({
              'esPro': true,
              'bodega': {
                'idBodega': 3,
                'nombreComercial': 'Bodega KARLIZ',
                'plan': 'PRO',
                'esPro': true,
              },
              'categorias': ['Gaseosas y Bebidas', 'Golosinas y Chocolates'],
              'productos': prods,
            }),
            200,
            headers: {'content-type': 'application/json; charset=utf-8'},
          );
        });

        await tester.pumpWidget(
          MaterialApp(
            home: CatalogoPublicoScreen(
              tiendaSlug: 'bodega-karliz',
              httpClient: client,
            ),
          ),
        );
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);

        // Layout Desktop 3-Zonas + Vitrinas + Header limpio + Canasta Lateral en Vivo
        expect(find.text('Lo más pedido y ofertas'), findsOneWidget);
        expect(find.text('Galletas, Snacks y Antojos'), findsOneWidget);
        expect(find.text('Tu Canasta (0)'), findsOneWidget);
        expect(find.text('EMPIEZA RÁPIDO EN 1 TOQUE'), findsOneWidget);
        expect(find.text('Todas las marcas'), findsOneWidget);
        expect(find.text('Hasta S/ 2.00'), findsNothing);
        expect(find.text('Retornables'), findsNothing);
        expect(find.text('Gaseosas'), findsOneWidget);
        expect(find.text('Gaseosas y Bebidas'), findsNothing);

        // Agregar desde el botón + actualiza la canasta lateral sin abrir modales
        await tester.tap(find.byTooltip('Agregar').first);
        await tester.pumpAndSettle();

        expect(find.text('Tu Canasta (1)'), findsOneWidget);
        expect(find.text('Ver Pedido y Pago (Yape / Plin)'), findsOneWidget);

        // Desplazar hasta el pie del catálogo para verificar el apartado de inscripción a CajaYa POS
        await tester.drag(
          find.byType(CustomScrollView).first,
          const Offset(0, -1400),
        );
        await tester.pumpAndSettle();

        expect(find.text('POTENCIADO POR CAJAYA CLOUD POS'), findsOneWidget);
        expect(find.text('Inscribir mi negocio gratis'), findsOneWidget);
        expect(find.text('Conocer beneficios y planes'), findsOneWidget);

        // Abrir el modal informativo de CajaYa POS y verificar aviso transparente de mes gratis -> Plan Básico
        await tester.tap(find.text('Conocer beneficios y planes'));
        await tester.pumpAndSettle();

        expect(find.text('CONOCE CAJAYA CLOUD POS'), findsOneWidget);
        expect(
          find.text('Al terminar tu mes gratis de prueba (30 días)'),
          findsOneWidget,
        );
        expect(
          find.text('Catálogo Web Online y pedidos directos por WhatsApp'),
          findsOneWidget,
        );
        expect(tester.takeException(), isNull);
      },
    );
  });
}
