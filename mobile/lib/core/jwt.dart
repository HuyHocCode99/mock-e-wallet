import 'dart:convert';

/// Claims read from the JWT payload. NOT a verification (only the server can verify the
/// signature): used for UX, e.g. to know whether a stored token has already expired.
class JwtClaims {
  const JwtClaims({required this.subject, required this.role, required this.expiresAt});

  final String subject;
  final String role;
  final DateTime expiresAt;

  bool get isExpired => !expiresAt.isAfter(DateTime.now());

  static JwtClaims? decode(String token) {
    try {
      final parts = token.split('.');
      if (parts.length != 3) return null;
      final payload = jsonDecode(utf8.decode(base64Url.decode(base64Url.normalize(parts[1])))) as Map<String, dynamic>;
      return JwtClaims(
        subject: payload['sub'] as String,
        role: payload['role'] as String,
        expiresAt: DateTime.fromMillisecondsSinceEpoch((payload['exp'] as num).toInt() * 1000),
      );
    } catch (_) {
      return null;
    }
  }
}
