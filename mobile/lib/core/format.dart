/// Small formatting helpers (no intl dependency).
String _two(int v) => v.toString().padLeft(2, '0');

/// "2026-11-03T08:41:39.123Z" -> "15:41 · 03/11/2026" (device local time).
String formatDateTime(String iso) {
  final d = DateTime.tryParse(iso)?.toLocal();
  if (d == null) return iso;
  return '${_two(d.hour)}:${_two(d.minute)} · ${_two(d.day)}/${_two(d.month)}/${d.year}';
}

/// "0912345678" -> "0912 345 678"
String formatPhone(String phone) {
  final p = phone.trim();
  if (p.length != 10) return p;
  return '${p.substring(0, 4)} ${p.substring(4, 7)} ${p.substring(7)}';
}

/// Vietnamese mobile number, same rule as the backend (0 or +84, then 3/5/7/8/9, then 8 digits).
final RegExp vnPhone = RegExp(r'^(\+84|0)[35789]\d{8}$');

String normalizePhone(String phone) {
  final p = phone.replaceAll(' ', '').trim();
  return p.startsWith('+84') ? '0${p.substring(3)}' : p;
}
