import 'package:flutter_secure_storage/flutter_secure_storage.dart';

/// Where the session lives. The JWT is a bearer secret: it goes to the platform's secure store
/// (Android Keystore, iOS Keychain, libsecret on Linux), never SharedPreferences, which is a
/// plain-text file readable on rooted devices and copied into backups.
/// Limitation: on the web, secure storage is only encrypted localStorage.
abstract class TokenStorage {
  Future<StoredSession?> read();
  Future<void> save(StoredSession session);
  Future<void> clear();
}

class StoredSession {
  const StoredSession({required this.token, required this.phone});
  final String token;
  final String phone; // not secret; kept to greet the user and to build the QR screen title
}

class SecureTokenStorage implements TokenStorage {
  SecureTokenStorage([FlutterSecureStorage? storage]) : _storage = storage ?? const FlutterSecureStorage();

  final FlutterSecureStorage _storage;
  static const _tokenKey = 'mw.access_token';
  static const _phoneKey = 'mw.phone';

  @override
  Future<StoredSession?> read() async {
    final token = await _storage.read(key: _tokenKey);
    if (token == null) return null;
    return StoredSession(
      token: token,
      phone: await _storage.read(key: _phoneKey) ?? '',
    );
  }

  @override
  Future<void> save(StoredSession session) async {
    await _storage.write(key: _tokenKey, value: session.token);
    await _storage.write(key: _phoneKey, value: session.phone);
  }

  @override
  Future<void> clear() async {
    await _storage.delete(key: _tokenKey);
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
