import 'package:flutter_secure_storage/flutter_secure_storage.dart';

/// Where the session lives. Both tokens are bearer secrets: they go to the platform's secure store
/// (Android Keystore, iOS Keychain, libsecret on Linux), never SharedPreferences, which is a
/// plain-text file readable on rooted devices and copied into backups.
/// Limitation: on the web, secure storage is only encrypted localStorage.
abstract class TokenStorage {
  Future<StoredSession?> read();
  Future<void> save(StoredSession session);
  Future<void> clear();
}

class StoredSession {
  const StoredSession({required this.token, required this.phone, this.refreshToken, this.refreshExpiresAt});

  /// Builds a session from the backend's LoginResponse (login and refresh return the same shape).
  factory StoredSession.fromAuthJson(Map<String, dynamic> json, {required String phone}) => StoredSession(
    token: json['accessToken'] as String,
    refreshToken: json['refreshToken'] as String?,
    refreshExpiresAt: DateTime.tryParse(json['refreshExpiresAt'] as String? ?? ''),
    phone: phone,
  );

  /// Access token (JWT, 15 minutes).
  final String token;

  /// Single-use, rotated on every refresh. Null only for sessions saved before refresh tokens existed.
  final String? refreshToken;
  final DateTime? refreshExpiresAt;
  final String phone; // not secret; kept to greet the user and to build the QR screen title

  bool get canRefresh => refreshToken != null && refreshExpiresAt != null && refreshExpiresAt!.isAfter(DateTime.now());
}

class SecureTokenStorage implements TokenStorage {
  SecureTokenStorage([FlutterSecureStorage? storage]) : _storage = storage ?? const FlutterSecureStorage();

  final FlutterSecureStorage _storage;
  static const _tokenKey = 'mw.access_token';
  static const _refreshKey = 'mw.refresh_token';
  static const _refreshExpiryKey = 'mw.refresh_expires_at';
  static const _phoneKey = 'mw.phone';

  @override
  Future<StoredSession?> read() async {
    final token = await _storage.read(key: _tokenKey);
    if (token == null) return null;
    return StoredSession(
      token: token,
      refreshToken: await _storage.read(key: _refreshKey),
      refreshExpiresAt: DateTime.tryParse(await _storage.read(key: _refreshExpiryKey) ?? ''),
      phone: await _storage.read(key: _phoneKey) ?? '',
    );
  }

  @override
  Future<void> save(StoredSession session) async {
    await _storage.write(key: _tokenKey, value: session.token);
    await _storage.write(key: _refreshKey, value: session.refreshToken);
    await _storage.write(key: _refreshExpiryKey, value: session.refreshExpiresAt?.toUtc().toIso8601String());
    await _storage.write(key: _phoneKey, value: session.phone);
  }

  @override
  Future<void> clear() async {
    await _storage.delete(key: _tokenKey);
    await _storage.delete(key: _refreshKey);
    await _storage.delete(key: _refreshExpiryKey);
    await _storage.delete(key: _phoneKey);
  }
}

/// For tests and previews.
class InMemoryTokenStorage implements TokenStorage {
  StoredSession? _session;

  @override
  Future<StoredSession?> read() async => _session;

  @override
  Future<void> save(StoredSession session) async => _session = session;

  @override
  Future<void> clear() async => _session = null;
}
