import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/core/money.dart';

void main() {
  group('Money', () {
    test('is exact where double is not (0.1 + 0.2 == 0.3)', () {
      expect(0.1 + 0.2 == 0.3, isFalse); // why we never use double
      expect(Money.parse('0.1') + Money.parse('0.2'), Money.parse('0.3'));
    });

    test('parses the backend format and writes it back unchanged', () {
      final m = Money.parse('1250000.5000');
      expect(m.toApi(), '1250000.5000');
      expect(Money.parse('20').toApi(), '20.0000');
      expect(Money.parse('-20.5').toApi(), '-20.5000');
    });

    test('rejects anything that is not a plain decimal with <= 4 fraction digits', () {
      for (final bad in ['', '1e3', '1.23456', '1,5', 'abc', '1.', '.5']) {
        expect(() => Money.parse(bad), throwsFormatException, reason: bad);
      }
    });

    test('formats for Vietnamese display', () {
      expect(Money.parse('1250000.0000').format(), '1.250.000 ₫');
      expect(Money.parse('1250000.5000').format(), '1.250.000,5 ₫');
      expect(Money.parse('-20.5').format(), '-20,5 ₫');
      expect(Money.dong(1000).format(signed: true), '+1.000 ₫');
      expect(Money.dong(999).format(symbol: false), '999');
      expect(Money.zero.format(), '0 ₫');
      expect(Money.dong(1250000).groupedInteger(), '1.250.000');
    });

    test('reads what the user typed', () {
      expect(Money.fromUserInput('1.250.000')?.toApi(), '1250000.0000');
      expect(Money.fromUserInput('50 000 ₫')?.toApi(), '50000.0000');
      expect(Money.fromUserInput(''), isNull);
      expect(Money.fromUserInput('12a'), isNull);
      expect(Money.fromUserInput('9' * 15), isNotNull); // NUMERIC(19,4): 15 integer digits
      expect(Money.fromUserInput('9' * 16), isNull);
    });

    test('compares', () {
      final a = Money.dong(100);
      final b = Money.parse('100.0001');
      expect(b > a, isTrue);
      expect(a < b, isTrue);
      expect((a - b).isNegative, isTrue);
      expect(Money.parse('100.0000'), Money.dong(100));
      expect(Money.parse('100.0000').hashCode, Money.dong(100).hashCode);
    });
  });
}
