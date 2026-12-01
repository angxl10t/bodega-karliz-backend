import 'dart:convert';

import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:google_fonts/google_fonts.dart';
import 'package:http/http.dart' as http;
import 'package:http/testing.dart';
import 'package:provider/provider.dart';
import 'package:shared_preferences/shared_preferences.dart';

import 'package:bodega_mobile/core/api_client.dart';
import 'package:bodega_mobile/core/notificaciones/notificacion_service.dart';
import 'package:bodega_mobile/core/offline/offline_sync_manager.dart';
import 'package:bodega_mobile/core/permisos_cajero_service.dart';
import 'package:bodega_mobile/core/theme_provider.dart';
import 'package:bodega_mobile/features/dashboard/dashboard_screen.dart';
import 'package:bodega_mobile/features/configuracion/configuracion_screen.dart';
import 'package:bodega_mobile/features/fiscal/monitor_nuevo_rus_modal.dart';
import 'package:bodega_mobile/features/home/bodega_service.dart';
import 'package:bodega_mobile/features/home/home_screen.dart';
import 'package:bodega_mobile/features/productos/producto_model.dart';
import 'package:bodega_mobile/features/productos/producto_service.dart';
import 'package:bodega_mobile/features/productos/productos_screen.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUpAll(() {
    GoogleFonts.config.allowRuntimeFetching = false;
  });

  group('Block 3 - RBAC, Configuración y Resiliencia UI', () {
    test('BodegaService.actualizarConfiguracion lanza excepción en HTTP 403 aunque exista caché', () async {
      FlutterSecureStorage.setMockInitialValues({
        'jwt_token': 'token_test',
        'id_bodega': '1',
      });
      SharedPreferences.setMockInitialValues({});
      BodegaService.clearCache();

      final mockHttp = MockClient((request) async {
        if (request.method == 'GET' &&
            request.url.path.endsWith('/bodegas/mi-bodega')) {
          return http.Response(
            jsonEncode({
              'idBodega': 1,
              'nombreComercial': 'Bodega Inicial',
              'colorPrimario': '#2563EB',
              'plan': 'PRO',
              'estado': true,
            }),
            200,
            headers: {'content-type': 'application/json'},
          );
        }
        if (request.method == 'PUT' &&
            request.url.path.endsWith('/bodegas/configuracion')) {
          return http.Response(
            jsonEncode({'error': 'Sin permisos para editar tienda'}),
            403,
            headers: {'content-type': 'application/json'},
          );
        }
        return http.Response('Not found', 404);
      });

      final service = BodegaService(client: ApiClient(client: mockHttp));
      final inicial = await service.obtenerMiBodega(forceRefresh: true);
      expect(inicial?.nombreComercial, equals('Bodega Inicial'));

      await expectLater(
        () => service.actualizarConfiguracion(nombreComercial: 'Hacker POS'),
        throwsA(
          isA<Exception>().having(
            (e) => e.toString(),
            'message',
            contains('Sin permisos para editar tienda'),
          ),
        ),
      );
    });

    testWidgets(
      'DashboardScreen como CAJERO oculta herramientas admin y protege Valor en Mercadería',
      (tester) async {
        tester.view.physicalSize = const Size(1280, 900);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);

        FlutterSecureStorage.setMockInitialValues({
          'jwt_token': 'cajero_token',
          'user_rol': 'CAJERO',
          'username': 'cajero1',
          'nombre_bodega': 'Bodega Karliz',
          'plan_bodega': 'PRO',
          'id_bodega': '1',
        });
        SharedPreferences.setMockInitialValues({
          'plan_bodega': 'PRO',
          'id_bodega': '1',
          'cajaya_operaciones_favoritas': [
            'bodega_online',
            'promociones',
            'analitica_bi',
          ],
        });
        PermisosCajeroService.resetMemory();

        await tester.pumpWidget(
          MaterialApp(
            home: Scaffold(body: DashboardScreen(onNavigateTab: (_) {})),
          ),
        );
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 200));

        expect(find.text('Valor en Mercadería'), findsOneWidget);
        expect(find.text('Protegido'), findsOneWidget);
        expect(find.text('Solo Administrador'), findsOneWidget);

        expect(find.text('Mi Bodega Online'), findsNothing);
        expect(find.text('Promociones & Ofertas'), findsNothing);
        expect(find.text('Analítica & BI'), findsNothing);
      },
    );

    testWidgets(
      'HomeScreen Desktop como CAJERO oculta sección ADMINISTRACIÓN en barra lateral',
      (tester) async {
        tester.view.physicalSize = const Size(1280, 900);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);

        FlutterSecureStorage.setMockInitialValues({
          'jwt_token': 'cajero_token',
          'user_rol': 'CAJERO',
          'username': 'cajero1',
          'nombre_bodega': 'Bodega Karliz',
          'plan_bodega': 'PRO',
          'id_bodega': '1',
        });
        SharedPreferences.setMockInitialValues({
          'plan_bodega': 'PRO',
          'id_bodega': '1',
          'briefing_visto_fecha':
              '${DateTime.now().year}-${DateTime.now().month}-${DateTime.now().day}',
        });

        await tester.pumpWidget(
          ChangeNotifierProvider<ThemeProvider>(
            create: (_) => ThemeProvider(),
            child: const MaterialApp(home: HomeScreen()),
          ),
        );
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 200));

        expect(find.text('OPERACIONES POS'), findsOneWidget);
        expect(find.text('ADMINISTRACIÓN'), findsNothing);
        expect(find.text('Panel & Configuración'), findsNothing);
        expect(find.text('Mi Bodega Online'), findsNothing);
        expect(find.text('Promociones & Ofertas'), findsNothing);

        // Avanzar y limpiar timers pendientes creados por HomeScreen / SyncManager / SSE
        await tester.pump(const Duration(milliseconds: 600));
        await tester.pumpWidget(const SizedBox.shrink());
        OfflineSyncManager.instance.resetSession();
        NotificacionService.resetSession();
        await tester.pump();
      },
    );

    testWidgets(
      'MonitorNuevoRusModal renderiza barra con LinearGradient sin error cuando progresoCat2 <= 0.62',
      (tester) async {
        FlutterSecureStorage.setMockInitialValues({'id_bodega': '1'});
        SharedPreferences.setMockInitialValues({});

        await tester.pumpWidget(
          const MaterialApp(home: Scaffold(body: MonitorNuevoRusModal())),
        );
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 200));

        expect(tester.takeException(), isNull);
        expect(find.text('Frente Fiscal & Tributario'), findsOneWidget);
      },
    );

    testWidgets(
      'ConfiguracionScreen Tab Plan formatea fechaVencimientoPlan ISO como dd/MM/yyyy',
      (tester) async {
        tester.view.physicalSize = const Size(1280, 900);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);

        FlutterSecureStorage.setMockInitialValues({
          'jwt_token': 'admin_token',
          'user_rol': 'ADMIN',
          'id_bodega': '1',
          'plan_bodega': 'PRO',
        });
        SharedPreferences.setMockInitialValues({'id_bodega': '1'});
        BodegaService.setMockMiBodega(
          BodegaInfo(
            idBodega: 1,
            nombreComercial: 'Bodega KARLIZ',
            colorPrimario: '#2563EB',
            plan: 'PRO',
            estado: true,
            fechaVencimientoPlan: '2026-12-12T10:56:37.208292-05:00',
          ),
        );
        addTearDown(BodegaService.clearCache);

        await tester.pumpWidget(
          ChangeNotifierProvider<ThemeProvider>(
            create: (_) => ThemeProvider(),
            child: const MaterialApp(
              home: ConfiguracionScreen(tabInicial: ConfiguracionTab.plan),
            ),
          ),
        );
        await tester.pumpAndSettle();

        expect(find.text('Vigente hasta el 12/12/2026'), findsOneWidget);
      },
    );

    testWidgets(
      'ProductosScreen como CAJERO sin verCostosYMargen oculta Capital Invertido y porcentajes de margen',
      (tester) async {
        tester.view.physicalSize = const Size(1280, 900);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.resetPhysicalSize);
        addTearDown(tester.view.resetDevicePixelRatio);

        FlutterSecureStorage.setMockInitialValues({
          'jwt_token': 'cajero_token',
          'user_rol': 'CAJERO',
          'username': 'cajero1',
          'id_bodega': '1',
          'plan_bodega': 'PRO',
        });
        SharedPreferences.setMockInitialValues({'id_bodega': '1'});
        PermisosCajeroService.resetMemory();
        ProductoService.setMockProductos([
          Producto(
            idProducto: 1,
            codigo: 'SKU-01',
            nombre: 'Arroz Extra 1kg',
            precioVenta: 4.50,
            precioCosto: 3.00,
            stockActual: 20.0,
            stockMinimo: 5.0,
          ),
        ]);
        BodegaService.setMockMiBodega(
          BodegaInfo(
            idBodega: 1,
            nombreComercial: 'Bodega KARLIZ',
            colorPrimario: '#2563EB',
            plan: 'PRO',
            estado: true,
          ),
        );
        addTearDown(() {
          ProductoService.invalidateCache();
          BodegaService.clearCache();
        });

        await tester.pumpWidget(
          const MaterialApp(home: Scaffold(body: ProductosScreen())),
        );
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 200));

        expect(find.text('CAPITAL INVERTIDO'), findsOneWidget);
        expect(find.text('Protegido'), findsOneWidget);
        expect(find.text('Solo Administrador'), findsOneWidget);
        expect(find.text('S/ 60.00'), findsNothing);
        expect(find.textContaining('% margen'), findsNothing);
        expect(find.textContaining('Margen '), findsNothing);
      },
    );
  });
}
