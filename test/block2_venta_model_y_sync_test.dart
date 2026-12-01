import 'package:flutter_test/flutter_test.dart';
import 'package:bodega_mobile/features/ventas/venta_model.dart';
import 'package:bodega_mobile/features/ventas/venta_service.dart';

void main() {
  group('Block 2 - VentaEnvio y RegistroVentaResult', () {
    test(
      'VentaEnvio serializa descuentoTotal, motivoDescuento, variante y notas',
      () {
        final envio = VentaEnvio(
          idCliente: 5,
          clienteDocumento: '12345678',
          clienteNombre: 'Cliente Demo',
          metodoPago: 'Efectivo',
          montoRecibido: 50.0,
          descuentoTotal: 3.555,
          motivoDescuento: 'Cliente frecuente',
          detalles: [
            VentaDetalleEnvio(
              idProducto: 12,
              cantidad: 2,
              variante: 'Helada',
              notas: 'Sin bolsa',
            ),
          ],
        );

        final json = envio.toJson();
        expect(json['descuentoTotal'], equals(3.56));
        expect(json['motivoDescuento'], equals('Cliente frecuente'));

        final detalles = json['detalles'] as List<dynamic>;
        expect(detalles.length, equals(1));
        expect(detalles.first['variante'], equals('Helada'));
        expect(detalles.first['notas'], equals('Sin bolsa'));
      },
    );

    test('VentaEnvio omite campos opcionales vacios o descuentoTotal <= 0', () {
      final envio = VentaEnvio(
        clienteNombre: 'Público General',
        metodoPago: 'Yape',
        descuentoTotal: 0.0,
        motivoDescuento: '',
        detalles: [
          VentaDetalleEnvio(
            idProducto: 1,
            cantidad: 1,
            variante: '',
            notas: null,
          ),
        ],
      );

      final json = envio.toJson();
      expect(json.containsKey('descuentoTotal'), isFalse);
      expect(json.containsKey('motivoDescuento'), isFalse);
      final detalle = (json['detalles'] as List<dynamic>).first as Map;
      expect(detalle.containsKey('variante'), isFalse);
      expect(detalle.containsKey('notas'), isFalse);
    });

    test(
      'RegistroVentaResult distingue errores de negocio vs errores de red',
      () {
        final businessError = RegistroVentaResult(
          success: false,
          errorMessage: 'Stock insuficiente por error de red en almacen',
        );
        expect(businessError.isNetworkError, isFalse);

        final transportError = RegistroVentaResult(
          success: false,
          errorMessage: 'Timeout',
          isNetworkError: true,
        );
        expect(transportError.isNetworkError, isTrue);
      },
    );
  });
}
