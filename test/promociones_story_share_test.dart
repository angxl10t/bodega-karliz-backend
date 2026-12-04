import 'package:bodega_mobile/features/promociones/compartir_promo_story_modal.dart';
import 'package:bodega_mobile/features/promociones/promocion_model.dart';
import 'package:bodega_mobile/features/promociones/promocion_service.dart';
import 'package:bodega_mobile/features/promociones/promociones_screen.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:google_fonts/google_fonts.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUpAll(() {
    GoogleFonts.config.allowRuntimeFetching = false;
  });

  setUp(() {
    FlutterSecureStorage.setMockInitialValues({});
    SharedPreferences.setMockInitialValues({});
  });

  tearDown(() {
    PromocionService.setMockData(promociones: null, sugerencias: null);
  });

  group('Compartir Promoción Estado WhatsApp (Diseño B)', () {
    test('construirUrlCatalogo y construirMensajeWhatsApp generan el enlace individual de cada tienda', () {
      final urlAuto = CompartirPromoStoryModal.construirUrlCatalogo(
        nombreBodega: 'Bodega KARLIZ',
      );
      expect(
        urlAuto,
        equals(
          'https://cajaya-pos.onrender.com/#/catalogo?tienda=bodega-karliz',
        ),
      );

      final urlCustom = CompartirPromoStoryModal.construirUrlCatalogo(
        nombreBodega: 'Bodega KARLIZ',
        slugPreferido: 'Don Pepe Express',
      );
      expect(
        urlCustom,
        equals(
          'https://cajaya-pos.onrender.com/#/catalogo?tienda=don-pepe-express',
        ),
      );

      const promo = Promocion(
        idPromocion: 7,
        titulo: 'Combo Lonchera Casino + Cifrut',
        descripcion: 'Galleta Casino Menta + Cifrut Citrus 500ml',
        tipoPromocion: 'COMBO_HUESO',
        alcance: 'COMBO',
        valorDescuento: 20,
        precioCombo: 2.80,
        badgeTexto: 'COMBO -20%',
        colorBadge: '#EA580C',
        nombreProductoPrincipal: 'Galleta Casino Menta 68g',
        nombreProductoSecundario: 'Cifrut Citrus 500ml',
      );

      final msg = CompartirPromoStoryModal.construirMensajeWhatsApp(
        promo: promo,
        nombreTienda: 'Bodega KARLIZ',
        catalogoUrl: urlAuto,
      );

      expect(msg, equals('📲 Pide directo en nuestro catálogo web:\n$urlAuto'));
    });

    testWidgets(
      'PromocionesScreen muestra botón Compartir sin overflow en móvil (360x800) y abre preview Diseño B',
      (tester) async {
        tester.view.physicalSize = const Size(360, 800);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        PromocionService.setMockData(
          promociones: const [
            Promocion(
              idPromocion: 10,
              titulo: 'Combo Casino + Inca Kola',
              descripcion: 'Pack lonchera irresistible para la tarde',
              tipoPromocion: 'COMBO_HUESO',
              alcance: 'COMBO',
              valorDescuento: 20,
              precioCombo: 4.50,
              badgeTexto: 'COMBO -20%',
              colorBadge: '#EA580C',
              nombreProductoPrincipal: 'Galleta Casino Menta 68g',
              nombreProductoSecundario: 'Inca Kola 500ml',
            ),
          ],
          sugerencias: const [],
        );

        await tester.pumpWidget(
          const MaterialApp(
            home: PromocionesScreen(isPro: true, nombreBodega: 'Bodega KARLIZ'),
          ),
        );
        await tester.pumpAndSettle();

        expect(tester.takeException(), isNull);
        expect(find.text('Compartir'), findsOneWidget);

        await tester.tap(find.text('Compartir'));
        await tester.pumpAndSettle();

        expect(find.text('Compartir en Estado de WhatsApp'), findsOneWidget);
        expect(find.text('BODEGA KARLIZ PRESENTA'), findsOneWidget);
        expect(find.text('💬 Responde para separarlo'), findsOneWidget);
        expect(find.text('Promoción vigente • Stock limitado'), findsOneWidget);
        expect(find.textContaining('delivery'), findsNothing);
        expect(
          find.descendant(
            of: find.byType(CompartirPromoStoryModal),
            matching: find.text('S/ 4.50'),
          ),
          findsOneWidget,
        );
        expect(
          find.textContaining(
            'cajaya-pos.onrender.com/#/catalogo?tienda=bodega-karliz',
          ),
          findsWidgets,
        );
        expect(find.text('Compartir Imagen + Copiar URL Web'), findsOneWidget);
        expect(tester.takeException(), isNull);
      },
    );

    testWidgets(
      'CompartirPromoStoryModal genera bytes PNG reales 9:16 y copia mensaje + URL individual al portapapeles',
      (tester) async {
        tester.view.physicalSize = const Size(420, 900);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(() {
          tester.view.resetPhysicalSize();
          tester.view.resetDevicePixelRatio();
        });

        String? copiedClipboardText;
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(SystemChannels.platform, (call) async {
              if (call.method == 'Clipboard.setData') {
                final args = call.arguments as Map<dynamic, dynamic>;
                copiedClipboardText = args['text']?.toString();
              }
              return null;
            });
        addTearDown(() {
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
              .setMockMethodCallHandler(SystemChannels.platform, null);
        });

        Uint8List? capturedBytes;
        String? capturedFileName;
        String? capturedMsg;

        const promo = Promocion(
          idPromocion: 22,
          titulo: '25% OFF en Galletas Victoria',
          descripcion: 'Casino, Tentación y Glacitas',
          tipoPromocion: 'PORCENTAJE',
          alcance: 'MARCA',
          marcaObjetivo: 'Victoria',
          valorDescuento: 25,
          badgeTexto: '-25% MARCA',
          colorBadge: '#2563EB',
        );

        await tester.pumpWidget(
          MaterialApp(
            home: Scaffold(
              body: CompartirPromoStoryModal(
                promocion: promo,
                nombreBodega: 'Minimarket El Sol',
                slugInicial: 'minimarket-el-sol',
                onShareOverride: (bytes, fileName, mensaje) async {
                  capturedBytes = bytes;
                  capturedFileName = fileName;
                  capturedMsg = mensaje;
                },
              ),
            ),
          ),
        );
        await tester.pumpAndSettle();

        await tester.runAsync(() async {
          await tester.tap(find.text('Compartir Imagen + Copiar URL Web'));
          await Future<void>.delayed(const Duration(milliseconds: 250));
        });
        await tester.pumpAndSettle();

        expect(capturedBytes, isNotNull);
        expect(capturedBytes!.length, greaterThan(1000));
        // Encabezado mágico estándar PNG: 89 50 4E 47
        expect(capturedBytes!.sublist(0, 4), equals([137, 80, 78, 71]));
        expect(capturedFileName, equals('promo_minimarket-el-sol_22.png'));
        expect(
          capturedMsg,
          equals(
            '📲 Pide directo en nuestro catálogo web:\nhttps://cajaya-pos.onrender.com/#/catalogo?tienda=minimarket-el-sol',
          ),
        );
        expect(copiedClipboardText, equals(capturedMsg));
        expect(find.text('💬 Responde para separarlo'), findsOneWidget);
        expect(find.textContaining('delivery'), findsNothing);
        expect(tester.takeException(), isNull);
      },
    );
  });
}
