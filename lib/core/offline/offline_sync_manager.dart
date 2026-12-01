import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:shared_preferences/shared_preferences.dart';

import '../../features/productos/producto_service.dart';
import '../../features/ventas/venta_service.dart';
import '../api_client.dart';
import '../secure_storage_service.dart';
import 'offline_catalog_service.dart';
import 'offline_models.dart';

class SyncBatchResult {
  final int totalPendientes;
  final int sincronizadas;
  final int fallidas;
  final String? mensaje;

  SyncBatchResult({
    required this.totalPendientes,
    required this.sincronizadas,
    required this.fallidas,
    this.mensaje,
  });

  bool get todosExitosos => totalPendientes > 0 && fallidas == 0;
}

/// Gestor de sincronización en segundo plano (SyncManager) para el POS Offline-First.
/// Controla la cola de ventas desconectadas, garantiza la entrega atómica mediante
/// UUIDs de idempotencia y sincroniza con el servidor cuando la red está disponible.
class OfflineSyncManager {
  static final OfflineSyncManager _instance = OfflineSyncManager._internal();
  static OfflineSyncManager get instance => _instance;
  OfflineSyncManager._internal() {
    SecureStorageService.registerSessionCleanup(resetSession);
  }

  final VentaService _ventaService = VentaService();
  final OfflineCatalogService _catalogService = OfflineCatalogService();
  final ApiClient _apiClient = ApiClient();

  static const String _keyPrefixQueue = 'cajaya_offline_sales_queue_';
  static const String _keyForceOffline = 'cajaya_pos_force_offline_mode';

  final List<OfflineVenta> _queue = [];
  Future<void>? _initFuture;
  int _sessionEpoch = 0;
  bool _isSyncing = false;
  bool _forceOffline = false;
  Timer? _autoSyncTimer;

  // Notificadores reactivos para la UI
  final ValueNotifier<List<OfflineVenta>> pendingSalesNotifier =
      ValueNotifier<List<OfflineVenta>>([]);
  final ValueNotifier<bool> isSyncingNotifier = ValueNotifier<bool>(false);
  final ValueNotifier<bool> isOfflineNotifier = ValueNotifier<bool>(false);
  final ValueNotifier<bool> forceOfflineNotifier = ValueNotifier<bool>(false);
  final ValueNotifier<DateTime?> lastSyncSuccessNotifier =
      ValueNotifier<DateTime?>(null);

  bool get isForceOffline => _forceOffline;
  int get pendingCount => _queue.length;
  double get pendingTotal => _queue.fold(0.0, (acc, v) => acc + v.total);

  /// Alterna o fuerza el Modo Offline Blindado (100% local, cero latencia de red)
  Future<void> setForceOffline(bool forzar) async {
    _forceOffline = forzar;
    forceOfflineNotifier.value = forzar;
    try {
      final prefs = await SharedPreferences.getInstance();
      await prefs.setBool(_keyForceOffline, forzar);
    } catch (_) {}

    if (forzar) {
      isOfflineNotifier.value = true;
    } else {
      final reachable = await checkServerReachable();
      isOfflineNotifier.value = !reachable;
      if (reachable && _queue.isNotEmpty) {
        syncPendingSales(isManual: false);
      }
    }
  }

  /// Inicializa el SyncManager y carga la cola persistente desde disco evitando carreras concurrentes
  Future<void> init() async {
    if (_initFuture != null) {
      return _initFuture;
    }
    final epoch = _sessionEpoch;
    final future = () async {
      await _loadQueue(expectedEpoch: epoch);
      if (_sessionEpoch == epoch) {
        startAutoSync();
      }
    }();
    _initFuture = future;
    try {
      await future;
    } catch (_) {
      if (_sessionEpoch == epoch && _initFuture == future) {
        _initFuture = null;
      }
      rethrow;
    }
  }

  Future<String> _getTenantId() async {
    final id = await SecureStorageService.read('id_bodega');
    return id ?? 'default_tenant';
  }

  /// Carga las ventas pendientes guardadas localmente
  Future<void> _loadQueue({int? expectedEpoch}) async {
    final epoch = expectedEpoch ?? _sessionEpoch;
    try {
      final tenant = await _getTenantId();
      final prefs = await SharedPreferences.getInstance();
      if (_sessionEpoch != epoch) return;

      _forceOffline = prefs.getBool(_keyForceOffline) ?? false;
      forceOfflineNotifier.value = _forceOffline;
      if (_forceOffline) {
        isOfflineNotifier.value = true;
      }
      final key = '$_keyPrefixQueue$tenant';

      _queue.clear();
      if (prefs.containsKey(key)) {
        final jsonString = prefs.getString(key);
        if (jsonString != null && jsonString.isNotEmpty) {
          final List<dynamic> list = jsonDecode(jsonString);
          for (final item in list) {
            try {
              _queue.add(OfflineVenta.fromJson(item as Map<String, dynamic>));
            } catch (err) {
              debugPrint(
                '[SyncManager] Error deserializando venta offline: $err',
              );
            }
          }
        }
      }
      _notifyQueueChanged();
      debugPrint(
        '[SyncManager] Cola offline inicializada: ${_queue.length} ventas pendientes (Bodega $tenant)',
      );
    } catch (e) {
      debugPrint('[SyncManager] Error cargando cola offline: $e');
    }
  }

  /// Guarda la cola actualizada en el almacenamiento local persistente
  Future<void> _saveQueue({int? expectedEpoch}) async {
    final epoch = expectedEpoch ?? _sessionEpoch;
    try {
      final tenant = await _getTenantId();
      final prefs = await SharedPreferences.getInstance();
      if (_sessionEpoch != epoch) return;

      final key = '$_keyPrefixQueue$tenant';
      final jsonList = _queue.map((v) => v.toJson()).toList();
      await prefs.setString(key, jsonEncode(jsonList));
      _notifyQueueChanged();
    } catch (e) {
      debugPrint('[SyncManager] Error guardando cola offline: $e');
    }
  }

  void _notifyQueueChanged() {
    pendingSalesNotifier.value = List.unmodifiable(_queue);
  }

  /// Registra y firma una venta de forma local durante un corte de internet
  Future<OfflineVenta> enqueueSale(OfflineVenta venta) async {
    await init();
    _queue.add(venta);
    await _saveQueue();

    // Descuenta el stock localmente en un ?nico lote para evitar serializaciones N+1
    final cantidadesPorProducto = <int, double>{};
    for (final det in venta.detalles) {
      cantidadesPorProducto[det.idProducto] =
          (cantidadesPorProducto[det.idProducto] ?? 0.0) + det.cantidad;
    }
    await _catalogService.deductBatchLocally(
      cantidadesPorProducto,
      idBodega: venta.idBodega > 0 ? venta.idBodega.toString() : null,
    );

    isOfflineNotifier.value = true;
    debugPrint(
      '[SyncManager] Venta encolada offline: ${venta.localTicket} (UUID: ${venta.uuid}), Total: S/ ${venta.total.toStringAsFixed(2)}',
    );

    // Intenta una sincronización inmediata en segundo plano
    syncPendingSales();

    return venta;
  }

  /// Comprueba rápidamente si el servidor backend está respondiendo
  Future<bool> checkServerReachable() async {
    try {
      final res = await _apiClient.get('/health');
      return res.statusCode == 200;
    } catch (_) {
      return false;
    }
  }

  /// Ejecuta la sincronización de todas las ventas pendientes en la cola
  Future<SyncBatchResult> syncPendingSales({bool isManual = false}) async {
    await init();

    if (_isSyncing) {
      return SyncBatchResult(
        totalPendientes: _queue.length,
        sincronizadas: 0,
        fallidas: 0,
        mensaje: 'Sincronización ya en curso',
      );
    }

    if (_queue.isEmpty) {
      isOfflineNotifier.value = false;
      return SyncBatchResult(
        totalPendientes: 0,
        sincronizadas: 0,
        fallidas: 0,
        mensaje: 'No hay ventas pendientes de sincronizar',
      );
    }

    _isSyncing = true;
    isSyncingNotifier.value = true;
    final epoch = _sessionEpoch;

    try {
      int sincronizadas = 0;
      int fallidas = 0;
      final totalInicial = _queue.length;

      debugPrint(
        '[SyncManager] Iniciando sincronización de $totalInicial ventas offline...',
      );

      // Procesa en orden FIFO estricto para mantener la cronología de transacciones
      // Filtra ventas que hayan superado el límite de reintentos por error permanente
      final copias = _queue.where((v) {
        if (v.estadoSync == 'PENDIENTE') return true;
        if (v.estadoSync == 'ERROR' && v.intentosSync < 5) return true;
        return false;
      }).toList();

      if (copias.isEmpty) {
        return SyncBatchResult(
          totalPendientes: _queue.length,
          sincronizadas: 0,
          fallidas: _queue.length,
          mensaje: 'Las ventas en cola tienen errores permanentes. Revísalas en la bandeja offline.',
        );
      }

      for (final venta in copias) {
        if (_sessionEpoch != epoch) {
          return SyncBatchResult(
            totalPendientes: 0,
            sincronizadas: sincronizadas,
            fallidas: fallidas,
            mensaje: 'Sesión reiniciada durante la sincronización.',
          );
        }

        venta.estadoSync = 'SINCRONIZANDO';
        venta.intentosSync++;
        venta.fechaUltimoIntento = DateTime.now();

        try {
          final res = await _ventaService.registrarVentaCompleta(
            venta.toVentaEnvio(),
          );
          if (_sessionEpoch != epoch) {
            return SyncBatchResult(
              totalPendientes: 0,
              sincronizadas: sincronizadas,
              fallidas: fallidas,
              mensaje: 'Sesión reiniciada durante la sincronización.',
            );
          }

          if (res.success) {
            // El servidor procesó o validó la idempotencia exitosamente
            _queue.removeWhere((v) => v.uuid == venta.uuid);
            sincronizadas++;
            debugPrint(
              '[SyncManager] Sincronización exitosa: ${venta.localTicket} -> ${res.venta?.serieCorrelativo}',
            );
          } else {
            final err = res.errorMessage ?? 'Error desconocido del servidor';
            venta.ultimoError = err;

            if (res.isNetworkError) {
              venta.estadoSync = 'PENDIENTE';
              fallidas++;
              isOfflineNotifier.value = true;
              debugPrint(
                '[SyncManager] Servidor aún no disponible. Pausando cola.',
              );
              break; // Detiene el lote hasta el siguiente reintento
            } else {
              // Error de negocio (ej: cliente dado de baja, validación tributaria)
              venta.estadoSync = 'ERROR';
              fallidas++;
              debugPrint(
                '[SyncManager] Error de negocio al sincronizar ${venta.localTicket}: $err',
              );
            }
          }
        } catch (e) {
          if (_sessionEpoch != epoch) {
            return SyncBatchResult(
              totalPendientes: 0,
              sincronizadas: sincronizadas,
              fallidas: fallidas,
              mensaje: 'Sesión reiniciada durante la sincronización.',
            );
          }
          venta.estadoSync = 'PENDIENTE';
          venta.ultimoError = e.toString();
          fallidas++;
          isOfflineNotifier.value = true;
          debugPrint(
            '[SyncManager] Error de red inesperado al sincronizar: $e',
          );
          break; // Detiene el lote
        }
      }

      if (_sessionEpoch == epoch) {
        await _saveQueue(expectedEpoch: epoch);
      }

      if (_sessionEpoch == epoch && sincronizadas > 0) {
        lastSyncSuccessNotifier.value = DateTime.now();
        isOfflineNotifier.value = false;

        // Refresca catálogo e inventario oficial desde el backend
        ProductoService.invalidateCache();
        unawaited(ProductoService().getProductos(forceRefresh: true));
        VentaService.notifyVentasChanged();
      }

      final resumen = SyncBatchResult(
        totalPendientes: totalInicial,
        sincronizadas: sincronizadas,
        fallidas: fallidas,
        mensaje: sincronizadas > 0
            ? '¡$sincronizadas venta(s) sincronizadas con éxito!'
            : 'No se pudo conectar con el servidor. Se reintentará automáticamente.',
      );

      return resumen;
    } finally {
      if (_sessionEpoch == epoch) {
        _isSyncing = false;
        isSyncingNotifier.value = false;
      }
    }
  }

  /// Inicia el chequeo periódico en segundo plano para sincronizar cuando regrese internet
  void startAutoSync({Duration interval = const Duration(seconds: 25)}) {
    _autoSyncTimer?.cancel();
    _autoSyncTimer = Timer.periodic(interval, (_) async {
      if (_forceOffline) return;
      if (_queue.isNotEmpty && !_isSyncing) {
        syncPendingSales();
      }
    });
  }

  /// Reinicia el estado en memoria y detiene la auto-sincronización al cerrar sesión o cambiar de bodega.
  void resetSession() {
    _sessionEpoch++;
    _autoSyncTimer?.cancel();
    _autoSyncTimer = null;
    _initFuture = null;
    _isSyncing = false;
    isSyncingNotifier.value = false;
    final hadQueue = _queue.isNotEmpty;
    _queue.clear();
    if (hadQueue ||
        pendingSalesNotifier.value.isNotEmpty ||
        isSyncingNotifier.value ||
        isOfflineNotifier.value ||
        lastSyncSuccessNotifier.value != null) {
      Future.microtask(() {
        isSyncingNotifier.value = false;
        isOfflineNotifier.value = false;
        lastSyncSuccessNotifier.value = null;
        _notifyQueueChanged();
      });
    }
  }

  /// Limpia la cola tanto en memoria como en almacenamiento para testing
  Future<void> clearQueueForTesting() async {
    _queue.clear();
    await _saveQueue();
    _notifyQueueChanged();
  }

  /// Descarta o elimina una venta offline fallida de la cola local
  Future<bool> descartarVentaOffline(String uuid) async {
    final idx = _queue.indexWhere((v) => v.uuid == uuid);
    if (idx != -1) {
      _queue.removeAt(idx);
      await _saveQueue();
      _notifyQueueChanged();
      return true;
    }
    return false;
  }

  /// Cancela el temporizador de auto-sincronización
  void dispose() {
    _autoSyncTimer?.cancel();
  }
}
