import 'dart:ui' as ui;

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:google_fonts/google_fonts.dart';
import 'package:lucide_icons_flutter/lucide_icons.dart';
import 'package:share_plus/share_plus.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../core/responsive_layout.dart';
import '../../core/secure_storage_service.dart';
import '../../core/theme.dart';
import '../../core/widgets/adaptive_modal.dart';
import '../../core/widgets/product_image_widget.dart';
import '../home/bodega_service.dart';
import '../home/mi_bodega_online_modal.dart';
import 'promocion_model.dart';

/// Modal que previsualiza una promoción en formato Estado de WhatsApp (9:16, Estilo Diseño B)
/// la convierte en PNG HD (1080x1920) con [RepaintBoundary], copia automáticamente el mensaje
/// junto a la URL individual del catálogo web de la tienda y abre la hoja nativa de compartir
/// (WhatsApp, Messenger, Instagram, etc.).
class CompartirPromoStoryModal extends StatefulWidget {
  final Promocion promocion;
  final String nombreBodega;
  final String? slugInicial;
  final Future<void> Function(
    Uint8List pngBytes,
    String fileName,
    String mensaje,
  )?
  onShareOverride;

  const CompartirPromoStoryModal({
    super.key,
    required this.promocion,
    required this.nombreBodega,
    this.slugInicial,
    this.onShareOverride,
  });

  static Future<void> show(
    BuildContext context, {
    required Promocion promocion,
    required String nombreBodega,
    String? slugInicial,
  }) {
    return AdaptiveModal.show(
      context: context,
      maxWidth: 500,
      builder: (ctx) => CompartirPromoStoryModal(
        promocion: promocion,
        nombreBodega: nombreBodega,
        slugInicial: slugInicial,
      ),
    );
  }

  /// Construye la URL web individual de la tienda, reutilizando exactamente
  /// la misma lógica de normalización de slug del catálogo público.
  static String construirUrlCatalogo({
    required String nombreBodega,
    String? slugPreferido,
  }) {
    final normalizedCustom =
        (slugPreferido != null && slugPreferido.trim().isNotEmpty)
        ? MiBodegaOnlineModal.normalizarSlug(slugPreferido.trim())
        : '';
    final slug = normalizedCustom.isNotEmpty
        ? normalizedCustom
        : MiBodegaOnlineModal.normalizarSlug(
            nombreBodega.trim().isNotEmpty ? nombreBodega.trim() : 'mi-bodega',
          );
    return 'https://cajaya-pos.onrender.com/#/catalogo?tienda=$slug';
  }

  /// Construye el mensaje breve para WhatsApp / Estados acompañado del enlace individual de la tienda.
  static String construirMensajeWhatsApp({
    required Promocion promo,
    required String nombreTienda,
    required String catalogoUrl,
  }) {
    return '📲 Pide directo en nuestro catálogo web:\n$catalogoUrl';
  }

  static String _badgeImpactoCorto(Promocion promo) {
    switch (promo.tipoPromocion) {
      case 'TRES_POR_DOS':
        return '3x2';
      case 'DOS_POR_UNO':
        return '2x1';
      case 'PORCENTAJE':
        if (promo.valorDescuento > 0) {
          return '-${promo.valorDescuento.toStringAsFixed(0)}%';
        }
        break;
      case 'MONTO_FIJO':
        if (promo.valorDescuento > 0) {
          return '-S/ ${promo.valorDescuento.toStringAsFixed(0)}';
        }
        break;
    }
    final cleaned = promo.badgeTexto
        .replaceAll(RegExp(r'[^\x20-\x7EÁÉÍÓÚáéíóúÑñ%+/.-]'), '')
        .trim();
    return cleaned.isNotEmpty ? cleaned : 'OFERTA';
  }

  @override
  State<CompartirPromoStoryModal> createState() =>
      _CompartirPromoStoryModalState();
}

class _CompartirPromoStoryModalState extends State<CompartirPromoStoryModal> {
  final GlobalKey _storyKey = GlobalKey();
  final BodegaService _bodegaService = BodegaService();

  late String _nombreTienda;
  String? _slugResolved;
  bool _procesando = false;

  @override
  void initState() {
    super.initState();
    _nombreTienda = widget.nombreBodega.trim().isNotEmpty
        ? widget.nombreBodega.trim()
        : 'Mi Bodega';
    _slugResolved = widget.slugInicial;
    _resolverDatosTienda();
  }

  Future<void> _resolverDatosTienda() async {
    try {
      final savedSlug = await SecureStorageService.read('tienda_slug');
      final info = await _bodegaService.obtenerMiBodega();
      if (!mounted) return;
      setState(() {
        if (info != null && info.nombreComercial.trim().isNotEmpty) {
          _nombreTienda = info.nombreComercial.trim();
        }
        final backendSlug = info?.slug?.trim();
        if (backendSlug != null && backendSlug.isNotEmpty) {
          _slugResolved = backendSlug;
        } else if (savedSlug != null && savedSlug.trim().isNotEmpty) {
          _slugResolved = savedSlug.trim();
        }
      });
    } catch (_) {
      // Mantiene fallback local construido con nombreBodega
    }
  }

  String get _catalogoUrl => CompartirPromoStoryModal.construirUrlCatalogo(
    nombreBodega: _nombreTienda,
    slugPreferido: _slugResolved,
  );

  String get _mensajeCompartir =>
      CompartirPromoStoryModal.construirMensajeWhatsApp(
        promo: widget.promocion,
        nombreTienda: _nombreTienda,
        catalogoUrl: _catalogoUrl,
      );

  Color _parseColor(String hex) {
    try {
      String clean = hex.replaceAll('#', '').trim();
      if (clean.length == 6) clean = 'FF$clean';
      final val = int.tryParse(clean, radix: 16);
      if (val != null) return Color(val);
    } catch (_) {}
    return const Color(0xFFEA580C);
  }

  String _limpiarTexto(String raw) {
    return raw.replaceAll(RegExp(r'\s+'), ' ').trim();
  }

  String _vigenciaCorta(Promocion p) {
    if (p.fechaFin == null || p.fechaFin!.trim().isEmpty) {
      return 'Promoción vigente • Stock limitado';
    }
    final dt = DateTime.tryParse(p.fechaFin!.trim());
    if (dt == null) return 'Promoción vigente • Stock limitado';
    final d = dt.day.toString().padLeft(2, '0');
    final m = dt.month.toString().padLeft(2, '0');
    return 'Válido hasta $d/$m • Stock limitado';
  }

  Future<Uint8List?> _capturarImagenPng() async {
    final renderObject = _storyKey.currentContext?.findRenderObject();
    if (renderObject is! RenderRepaintBoundary) return null;

    for (final ratio in const [3.0, 2.0]) {
      try {
        final ui.Image image = await renderObject.toImage(pixelRatio: ratio);
        final ByteData? byteData = await image.toByteData(
          format: ui.ImageByteFormat.png,
        );
        image.dispose();
        if (byteData != null) {
          return byteData.buffer.asUint8List();
        }
      } catch (_) {
        // Reintentar con menor pixelRatio si la plataforma limita memoria
      }
    }
    return null;
  }

  Future<void> _copiarSoloMensajeYUrl() async {
    await Clipboard.setData(ClipboardData(text: _mensajeCompartir));
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      const SnackBar(
        content: Text(
          '¡Mensaje y URL del catálogo copiados! Listos para pegar en tu estado.',
        ),
        backgroundColor: Color(0xFF10B981),
      ),
    );
  }

  Future<void> _compartirImagenYUrl() async {
    if (_procesando) return;
    setState(() => _procesando = true);

    try {
      // Copiar siempre el mensaje + enlace individual antes de lanzar la hoja de compartir
      // para que el bodeguero pueda pegarlo en el pie de foto de su Estado de WhatsApp.
      await Clipboard.setData(ClipboardData(text: _mensajeCompartir));

      final pngBytes = await _capturarImagenPng();
      if (pngBytes == null) {
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(
              content: Text(
                'Se copió el mensaje con tu URL web al portapapeles. Abriendo WhatsApp...',
              ),
              backgroundColor: Color(0xFF2563EB),
            ),
          );
        }
        await _abrirWhatsAppTexto();
        return;
      }

      final slugSafe = MiBodegaOnlineModal.normalizarSlug(_nombreTienda);
      final fileName =
          'promo_${slugSafe.isEmpty ? "tienda" : slugSafe}_${widget.promocion.idPromocion}.png';

      if (widget.onShareOverride != null) {
        await widget.onShareOverride!(pngBytes, fileName, _mensajeCompartir);
      } else {
        final xFile = XFile.fromData(
          pngBytes,
          mimeType: 'image/png',
          name: fileName,
        );
        await SharePlus.instance.share(
          ShareParams(
            files: [xFile],
            text: _mensajeCompartir,
            subject: '${widget.promocion.titulo} • $_nombreTienda',
            downloadFallbackEnabled: true,
          ),
        );
      }

      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              kIsWeb
                  ? '¡Imagen generada y mensaje + URL de tienda copiados al portapapeles!'
                  : '¡Imagen lista para compartir y mensaje + URL copiados al portapapeles!',
            ),
            backgroundColor: const Color(0xFF10B981),
            duration: const Duration(seconds: 4),
          ),
        );
      }
    } catch (_) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text(
              'Mensaje y URL del catálogo copiados al portapapeles. Puedes compartirlo directo en WhatsApp.',
            ),
            backgroundColor: Color(0xFF2563EB),
          ),
        );
      }
    } finally {
      if (mounted) setState(() => _procesando = false);
    }
  }

  Future<void> _abrirWhatsAppTexto() async {
    final uri = Uri.parse(
      'https://wa.me/?text=${Uri.encodeComponent(_mensajeCompartir)}',
    );
    try {
      await launchUrl(uri, mode: LaunchMode.externalApplication);
    } catch (_) {
      try {
        await launchUrl(uri, mode: LaunchMode.platformDefault);
      } catch (_) {}
    }
  }

  @override
  Widget build(BuildContext context) {
    final isDark = Theme.of(context).brightness == Brightness.dark;
    final isWide = ResponsiveLayout.isTabletOrLarger(context);
    final p = widget.promocion;
    final promoColor = _parseColor(p.colorBadge);

    return Align(
      alignment: isWide ? Alignment.center : Alignment.bottomCenter,
      heightFactor: isWide ? 1.0 : null,
      child: ConstrainedBox(
        constraints: BoxConstraints(
          maxWidth: 500,
          maxHeight: MediaQuery.sizeOf(context).height * (isWide ? 0.92 : 0.94),
        ),
        child: Container(
          decoration: BoxDecoration(
            color: isDark ? const Color(0xFF0F172A) : Colors.white,
            borderRadius: isWide
                ? BorderRadius.circular(24)
                : const BorderRadius.vertical(top: Radius.circular(28)),
            border: Border.all(
              color: isDark ? const Color(0xFF334155) : const Color(0xFFE2E8F0),
            ),
          ),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              // Header
              Container(
                padding: const EdgeInsets.fromLTRB(18, 14, 12, 14),
                decoration: BoxDecoration(
                  color: isDark
                      ? const Color(0xFF162032)
                      : const Color(0xFFF8FAFC),
                  borderRadius: isWide
                      ? const BorderRadius.vertical(top: Radius.circular(24))
                      : const BorderRadius.vertical(top: Radius.circular(28)),
                  border: Border(
                    bottom: BorderSide(
                      color: isDark
                          ? const Color(0xFF263348)
                          : const Color(0xFFE2E8F0),
                    ),
                  ),
                ),
                child: Row(
                  children: [
                    Container(
                      padding: const EdgeInsets.all(8),
                      decoration: BoxDecoration(
                        color: const Color(0xFF10B981).withValues(alpha: 0.15),
                        borderRadius: BorderRadius.circular(10),
                      ),
                      child: const Icon(
                        LucideIcons.share2,
                        size: 18,
                        color: Color(0xFF10B981),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            'Compartir en Estado de WhatsApp',
                            style: GoogleFonts.outfit(
                              fontSize: 15.5,
                              fontWeight: FontWeight.w800,
                              color: isDark
                                  ? Colors.white
                                  : const Color(0xFF0F172A),
                            ),
                          ),
                          Text(
                            'Formato vertical 9:16 + copia automática de tu URL web',
                            style: GoogleFonts.plusJakartaSans(
                              fontSize: 11,
                              color: AppTheme.getAdaptiveMutedText(isDark),
                            ),
                          ),
                        ],
                      ),
                    ),
                    IconButton(
                      onPressed: () => Navigator.pop(context),
                      icon: Icon(
                        LucideIcons.x,
                        size: 18,
                        color: isDark ? Colors.white70 : Colors.black54,
                      ),
                    ),
                  ],
                ),
              ),

              // Body: Vista previa 9:16 + Mensaje + URL
              Flexible(
                child: SingleChildScrollView(
                  padding: const EdgeInsets.fromLTRB(18, 14, 18, 10),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Center(
                        child: Container(
                          width: 248,
                          decoration: BoxDecoration(
                            borderRadius: BorderRadius.circular(24),
                            border: Border.all(
                              color: const Color(0xFF1E293B),
                              width: 4,
                            ),
                            boxShadow: [
                              BoxShadow(
                                color: promoColor.withValues(alpha: 0.25),
                                blurRadius: 24,
                                offset: const Offset(0, 10),
                              ),
                            ],
                          ),
                          child: ClipRRect(
                            borderRadius: BorderRadius.circular(20),
                            child: RepaintBoundary(
                              key: _storyKey,
                              child: AspectRatio(
                                aspectRatio: 9 / 16,
                                child: _buildDesignBStoryPoster(p, promoColor),
                              ),
                            ),
                          ),
                        ),
                      ),
                      const SizedBox(height: 14),

                      // Mensaje y URL que se copiarán automáticamente
                      Container(
                        padding: const EdgeInsets.all(12),
                        decoration: BoxDecoration(
                          color: isDark
                              ? const Color(0xFF162032)
                              : const Color(0xFFF8FAFC),
                          borderRadius: BorderRadius.circular(14),
                          border: Border.all(
                            color: isDark
                                ? const Color(0xFF263348)
                                : const Color(0xFFE2E8F0),
                          ),
                        ),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Row(
                              children: [
                                const Icon(
                                  LucideIcons.link,
                                  size: 13.5,
                                  color: Color(0xFF2563EB),
                                ),
                                const SizedBox(width: 6),
                                Expanded(
                                  child: Text(
                                    'MENSAJE Y URL WEB QUE SE COPIARÁN AL COMPARTIR',
                                    style: GoogleFonts.outfit(
                                      fontSize: 10,
                                      fontWeight: FontWeight.w800,
                                      letterSpacing: 0.4,
                                      color: isDark
                                          ? const Color(0xFF93C5FD)
                                          : const Color(0xFF1D4ED8),
                                    ),
                                  ),
                                ),
                                InkWell(
                                  onTap: _copiarSoloMensajeYUrl,
                                  borderRadius: BorderRadius.circular(8),
                                  child: Padding(
                                    padding: const EdgeInsets.symmetric(
                                      horizontal: 6,
                                      vertical: 2,
                                    ),
                                    child: Text(
                                      'Copiar',
                                      style: GoogleFonts.outfit(
                                        fontSize: 11.5,
                                        fontWeight: FontWeight.w800,
                                        color: const Color(0xFF10B981),
                                      ),
                                    ),
                                  ),
                                ),
                              ],
                            ),
                            const SizedBox(height: 6),
                            SelectableText(
                              _mensajeCompartir,
                              style: GoogleFonts.plusJakartaSans(
                                fontSize: 11,
                                color: isDark
                                    ? const Color(0xFFCBD5E1)
                                    : const Color(0xFF334155),
                                height: 1.35,
                              ),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ),

              // Botones de acción
              Padding(
                padding: const EdgeInsets.fromLTRB(18, 6, 18, 18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    ElevatedButton.icon(
                      onPressed: _procesando ? null : _compartirImagenYUrl,
                      style: ElevatedButton.styleFrom(
                        backgroundColor: const Color(0xFF10B981),
                        foregroundColor: Colors.white,
                        padding: const EdgeInsets.symmetric(vertical: 14),
                        shape: RoundedRectangleBorder(
                          borderRadius: BorderRadius.circular(14),
                        ),
                        elevation: 0,
                      ),
                      icon: _procesando
                          ? const SizedBox(
                              width: 17,
                              height: 17,
                              child: CircularProgressIndicator(
                                strokeWidth: 2,
                                color: Colors.white,
                              ),
                            )
                          : const Icon(LucideIcons.send, size: 17),
                      label: Text(
                        _procesando
                            ? 'Generando imagen 9:16...'
                            : 'Compartir Imagen + Copiar URL Web',
                        style: GoogleFonts.outfit(
                          fontSize: 13.5,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                    ),
                    const SizedBox(height: 6),
                    Text(
                      kIsWeb
                          ? 'En móvil web comparte directo a WhatsApp/Messenger; en PC descarga el PNG y copia el enlace para pegarlo.'
                          : 'Abre WhatsApp, Messenger o Instagram con el banner 9:16 y deja tu URL web copiada para pegarla en tu Estado.',
                      textAlign: TextAlign.center,
                      style: GoogleFonts.plusJakartaSans(
                        fontSize: 10.5,
                        color: AppTheme.getAdaptiveMutedText(isDark),
                      ),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  /// Diseño B ("Oferta Flash Oscura"): formato vertical 9:16 de alto impacto
  /// inspirado en los banners del catálogo web de CajaYa.
  Widget _buildDesignBStoryPoster(Promocion p, Color promoColor) {
    final bool esCombo =
        p.alcance == 'COMBO' ||
        (p.nombreProductoSecundario != null &&
            p.nombreProductoSecundario!.trim().isNotEmpty);
    final String impactBadge = CompartirPromoStoryModal._badgeImpactoCorto(p);
    final String tituloLimpio = _limpiarTexto(p.titulo);
    final String? descLimpia = p.descripcion.trim().isNotEmpty
        ? _limpiarTexto(p.descripcion)
        : null;

    final String precioHero;
    final String subPrecio;
    if (p.precioCombo != null && p.precioCombo! > 0) {
      precioHero = 'S/ ${p.precioCombo!.toStringAsFixed(2)}';
      subPrecio = descLimpia ?? 'Combo especial disponible hoy';
    } else if (p.tipoPromocion == 'TRES_POR_DOS') {
      precioHero = 'LLEVA 3 PAGA 2';
      subPrecio = descLimpia ?? 'Válido en tienda y catálogo web';
    } else if (p.tipoPromocion == 'DOS_POR_UNO') {
      precioHero = 'LLEVA 2 PAGA 1';
      subPrecio = descLimpia ?? 'Válido en tienda y catálogo web';
    } else if (p.tipoPromocion == 'PORCENTAJE' && p.valorDescuento > 0) {
      precioHero = '${p.valorDescuento.toStringAsFixed(0)}% OFF';
      subPrecio = descLimpia ?? 'Descuento directo al instante';
    } else if (p.valorDescuento > 0) {
      precioHero = '-S/ ${p.valorDescuento.toStringAsFixed(2)}';
      subPrecio = descLimpia ?? 'Ahorro directo en tu compra';
    } else {
      precioHero = '¡APROVECHA HOY!';
      subPrecio = descLimpia ?? 'Oferta especial vigente';
    }

    final String eyebrowText = p.alcance == 'CATEGORIA'
        ? '⚡ OFERTA EN ${(p.categoriaObjetivo ?? "CATEGORÍA").toUpperCase()}'
        : (p.alcance == 'MARCA'
              ? '⚡ ESPECIAL MARCA ${(p.marcaObjetivo ?? "").toUpperCase()}'
              : '⚡ SOLO POR TIEMPO LIMITADO');

    return Container(
      decoration: BoxDecoration(
        gradient: RadialGradient(
          center: const Alignment(0, -0.22),
          radius: 0.95,
          colors: [
            promoColor.withValues(alpha: 0.34),
            const Color(0xFF0F172A),
            const Color(0xFF0B0F19),
          ],
          stops: const [0.0, 0.55, 1.0],
        ),
      ),
      padding: const EdgeInsets.fromLTRB(14, 15, 14, 13),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // Encabezado tienda + badge Flash
          Column(
            children: [
              Text(
                '${_nombreTienda.toUpperCase()} PRESENTA',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.center,
                style: GoogleFonts.outfit(
                  fontSize: 9.5,
                  fontWeight: FontWeight.w800,
                  letterSpacing: 1.0,
                  color: const Color(0xFF93C5FD),
                ),
              ),
              const SizedBox(height: 6),
              Container(
                padding: const EdgeInsets.symmetric(
                  horizontal: 10,
                  vertical: 4,
                ),
                decoration: BoxDecoration(
                  color: promoColor,
                  borderRadius: BorderRadius.circular(20),
                  boxShadow: [
                    BoxShadow(
                      color: promoColor.withValues(alpha: 0.45),
                      blurRadius: 10,
                      offset: const Offset(0, 3),
                    ),
                  ],
                ),
                child: Text(
                  eyebrowText,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  textAlign: TextAlign.center,
                  style: GoogleFonts.outfit(
                    fontSize: 9.5,
                    fontWeight: FontWeight.w900,
                    letterSpacing: 0.5,
                    color: Colors.white,
                  ),
                ),
              ),
              const SizedBox(height: 8),
              Text(
                tituloLimpio,
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                textAlign: TextAlign.center,
                style: GoogleFonts.outfit(
                  fontSize: 16.5,
                  fontWeight: FontWeight.w900,
                  height: 1.12,
                  color: Colors.white,
                ),
              ),
            ],
          ),

          const SizedBox(height: 10),

          // Propuesta 2 ("Cápsula Mini"): bloque blanco compacto solo para productos + tarjeta oscura de precio
          Expanded(
            child: Center(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  FractionallySizedBox(
                    widthFactor: esCombo ? 0.78 : 0.68,
                    child: Container(
                      constraints: const BoxConstraints(minHeight: 112),
                      padding: const EdgeInsets.symmetric(
                        horizontal: 10,
                        vertical: 13,
                      ),
                      decoration: BoxDecoration(
                        color: Colors.white,
                        borderRadius: BorderRadius.circular(24),
                        boxShadow: [
                          BoxShadow(
                            color: promoColor.withValues(alpha: 0.34),
                            blurRadius: 24,
                            spreadRadius: 1,
                          ),
                          BoxShadow(
                            color: Colors.black.withValues(alpha: 0.35),
                            blurRadius: 16,
                            offset: const Offset(0, 8),
                          ),
                        ],
                      ),
                      child: Stack(
                        clipBehavior: Clip.none,
                        alignment: Alignment.center,
                        children: [
                          if (esCombo)
                            Row(
                              mainAxisAlignment: MainAxisAlignment.center,
                              children: [
                                ProductImageWidget(
                                  imagenUrl: null,
                                  nombre: p.nombreProductoPrincipal ?? p.titulo,
                                  categoria: p.categoriaObjetivo,
                                  size: 56,
                                  borderRadius: 11,
                                  isDark: false,
                                  seamless: true,
                                ),
                                Container(
                                  margin: const EdgeInsets.symmetric(
                                    horizontal: 3,
                                  ),
                                  width: 20,
                                  height: 20,
                                  decoration: BoxDecoration(
                                    color: promoColor.withValues(alpha: 0.14),
                                    shape: BoxShape.circle,
                                  ),
                                  child: Center(
                                    child: Text(
                                      '+',
                                      style: GoogleFonts.outfit(
                                        fontSize: 13,
                                        fontWeight: FontWeight.w900,
                                        color: promoColor,
                                      ),
                                    ),
                                  ),
                                ),
                                ProductImageWidget(
                                  imagenUrl: null,
                                  nombre:
                                      p.nombreProductoSecundario ?? p.titulo,
                                  categoria: p.categoriaObjetivo,
                                  size: 56,
                                  borderRadius: 11,
                                  isDark: false,
                                  seamless: true,
                                ),
                              ],
                            )
                          else
                            ProductImageWidget(
                              imagenUrl: null,
                              nombre:
                                  p.nombreProductoPrincipal ??
                                  p.marcaObjetivo ??
                                  p.titulo,
                              categoria: p.categoriaObjetivo,
                              size: 86,
                              borderRadius: 13,
                              isDark: false,
                              seamless: true,
                            ),
                          Positioned(
                            top: -18,
                            right: -12,
                            child: Transform.rotate(
                              angle: 0.08,
                              child: Container(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 9,
                                  vertical: 5,
                                ),
                                decoration: BoxDecoration(
                                  color: promoColor,
                                  borderRadius: BorderRadius.circular(10),
                                  boxShadow: [
                                    BoxShadow(
                                      color: Colors.black.withValues(
                                        alpha: 0.28,
                                      ),
                                      blurRadius: 8,
                                      offset: const Offset(0, 3),
                                    ),
                                  ],
                                ),
                                child: Text(
                                  impactBadge,
                                  style: GoogleFonts.outfit(
                                    fontSize: 11,
                                    fontWeight: FontWeight.w900,
                                    color: Colors.white,
                                  ),
                                ),
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                  const SizedBox(height: 11),
                  FractionallySizedBox(
                    widthFactor: 0.90,
                    child: Container(
                      padding: const EdgeInsets.symmetric(
                        horizontal: 14,
                        vertical: 9,
                      ),
                      decoration: BoxDecoration(
                        color: Colors.white.withValues(alpha: 0.09),
                        borderRadius: BorderRadius.circular(14),
                        border: Border.all(
                          color: Colors.white.withValues(alpha: 0.18),
                        ),
                      ),
                      child: Column(
                        children: [
                          FittedBox(
                            fit: BoxFit.scaleDown,
                            child: Text(
                              precioHero,
                              style: GoogleFonts.outfit(
                                fontSize: 23,
                                fontWeight: FontWeight.w900,
                                height: 1.05,
                                color: const Color(0xFF6EE7B7),
                              ),
                            ),
                          ),
                          const SizedBox(height: 3),
                          Text(
                            subPrecio,
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                            textAlign: TextAlign.center,
                            style: GoogleFonts.plusJakartaSans(
                              fontSize: 9.8,
                              fontWeight: FontWeight.w600,
                              color: const Color(0xFFE2E8F0),
                              height: 1.25,
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ),

          const SizedBox(height: 10),

          // Franja inferior verde CTA + URL individual
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 9),
            decoration: BoxDecoration(
              gradient: const LinearGradient(
                colors: [Color(0xFF10B981), Color(0xFF059669)],
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
              ),
              borderRadius: BorderRadius.circular(13),
            ),
            child: Column(
              children: [
                Text(
                  '💬 Responde para separarlo',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  textAlign: TextAlign.center,
                  style: GoogleFonts.outfit(
                    fontSize: 10.5,
                    fontWeight: FontWeight.w800,
                    color: Colors.white,
                  ),
                ),
                const SizedBox(height: 2),
                Text(
                  _vigenciaCorta(p),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  textAlign: TextAlign.center,
                  style: GoogleFonts.plusJakartaSans(
                    fontSize: 8.8,
                    fontWeight: FontWeight.w600,
                    color: Colors.white.withValues(alpha: 0.92),
                  ),
                ),
                const SizedBox(height: 3),
                Text(
                  _catalogoUrl.replaceFirst('https://', ''),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  textAlign: TextAlign.center,
                  style: GoogleFonts.plusJakartaSans(
                    fontSize: 8.2,
                    fontWeight: FontWeight.w700,
                    color: const Color(0xFFECFDF5),
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
