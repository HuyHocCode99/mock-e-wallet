/// Exact money for the app. The backend sends NUMERIC(19,4) as strings ("1234.5000").
/// Stored as a BigInt of minor units (1/10 000); never a double (0.1 + 0.2 != 0.3).
class Money implements Comparable<Money> {
  const Money._(this.minor);

  /// Amount in units of 1/10 000.
  final BigInt minor;

  static final BigInt _factor = BigInt.from(10000);
  static final RegExp _apiPattern = RegExp(r'^-?\d+(\.\d{1,4})?$');
  static final Money zero = Money._(BigInt.zero);

  /// Parses the backend representation, e.g. "150.5000" or "-20".
  factory Money.parse(String value) {
    final v = value.trim();
    if (!_apiPattern.hasMatch(v)) {
      throw FormatException('Not a money value: $value');
    }
    final negative = v.startsWith('-');
    final parts = (negative ? v.substring(1) : v).split('.');
    final fraction = (parts.length > 1 ? parts[1] : '').padRight(4, '0');
    final m = BigInt.parse(parts[0]) * _factor + BigInt.parse(fraction);
    return Money._(negative ? -m : m);
  }

  /// Whole đồng (VND has no decimals in the UI).
  factory Money.dong(int dong) => Money._(BigInt.from(dong) * _factor);

  /// What the user typed: digits, optionally grouped with "." or spaces ("1.250.000").
  /// Returns null if empty, not a number, or more than 15 integer digits (NUMERIC(19,4)).
  static Money? fromUserInput(String text) {
    final digits = text.replaceAll(RegExp(r'[.\s₫,]'), '');
    if (digits.isEmpty || !RegExp(r'^\d{1,15}$').hasMatch(digits)) return null;
    return Money._(BigInt.parse(digits) * _factor);
  }

  bool get isZero => minor == BigInt.zero;
  bool get isNegative => minor < BigInt.zero;
  bool get isPositive => minor > BigInt.zero;

  Money operator +(Money other) => Money._(minor + other.minor);
  Money operator -(Money other) => Money._(minor - other.minor);
  bool operator >(Money other) => minor > other.minor;
  bool operator <(Money other) => minor < other.minor;

  @override
  int compareTo(Money other) => minor.compareTo(other.minor);

  @override
  bool operator ==(Object other) => other is Money && other.minor == minor;

  @override
  int get hashCode => minor.hashCode;

  /// Exact decimal string for the API: "1250000.0000". Sent as a JSON string (Jackson reads it as BigDecimal).
  String toApi() {
    final abs = minor.abs();
    final frac = (abs % _factor).toString().padLeft(4, '0');
    return '${isNegative ? '-' : ''}${abs ~/ _factor}.$frac';
  }

  /// "1.250.000" (integer part grouped with dots, used in input fields).
  String groupedInteger() => _group((minor.abs() ~/ _factor).toString());

  /// Vietnamese display: "1.250.000 ₫", "-20,5 ₫" (trailing zero decimals dropped).
  String format({bool symbol = true, bool signed = false}) {
    final abs = minor.abs();
    final frac = (abs % _factor).toString().padLeft(4, '0').replaceFirst(RegExp(r'0+$'), '');
    final sign = isNegative ? '-' : (signed && isPositive ? '+' : '');
    final number = '$sign${_group((abs ~/ _factor).toString())}${frac.isEmpty ? '' : ',$frac'}';
    return symbol ? '$number ₫' : number;
  }

  static String _group(String digits) => digits.replaceAllMapped(RegExp(r'\B(?=(\d{3})+(?!\d))'), (_) => '.');

  @override
  String toString() => toApi();
}
