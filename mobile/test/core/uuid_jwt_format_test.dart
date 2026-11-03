import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/core/format.dart';
import 'package:mock_wallet/core/jwt.dart';
import 'package:mock_wallet/core/uuid.dart';

import '../support/fakes.dart';

void main() {
  test('uuidV4 has the RFC 4122 version-4 shape and does not repeat', () {
    final v4 = RegExp(r'^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$');
    final all = List.generate(2000, (_) => uuidV4());
    expect(all.every(v4.hasMatch), isTrue);
    expect(all.toSet().length, all.length);
  });

  group('JwtClaims', () {
    test('reads sub, role and exp', () {
      final c = JwtClaims.decode(fakeJwt(sub: 'abc', role: 'ADMIN'))!;
      expect(c.subject, 'abc');
      expect(c.role, 'ADMIN');
      expect(c.isExpired, isFalse);
    });

    test('expired token', () {
      expect(JwtClaims.decode(fakeJwt(validFor: const Duration(minutes: -1)))!.isExpired, isTrue);
    });

    test('garbage gives null instead of throwing', () {
      expect(JwtClaims.decode('not-a-jwt'), isNull);
      expect(JwtClaims.decode('a.b.c'), isNull);
    });
  });

  group('format', () {
    test('phone helpers', () {
      expect(formatPhone('0912345678'), '0912 345 678');
      expect(normalizePhone('+84912345678'), '0912345678');
      expect(vnPhone.hasMatch('0912345678'), isTrue);
      expect(vnPhone.hasMatch('0123456789'), isFalse);
    });

    test('date in local time', () {
      final local = DateTime(2026, 11, 3, 15, 41).toUtc().toIso8601String();
      expect(formatDateTime(local), '15:41 · 03/11/2026');
      expect(formatDateTime('nope'), 'nope');
    });
  });
}
