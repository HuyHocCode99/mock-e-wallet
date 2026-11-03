import '../../core/uuid.dart';

/// Client half of idempotency: ONE X-Idempotency-Key per user intent.
///
/// The key is created the first time the user submits an intent (e.g. "send 150.000 to X")
/// and REUSED for every retry of that same intent: after a timeout the first request may
/// already have moved the money; retrying with the same key makes the server replay its
/// stored answer instead of charging twice. A new key is used only when the intent itself
/// changes (other receiver/amount/note) or after the operation completed.
class IntentKey {
  String? _key;
  String? _fingerprint;

  String keyFor(String fingerprint) {
    if (_key == null || _fingerprint != fingerprint) {
      _key = uuidV4();
      _fingerprint = fingerprint;
    }
    return _key!;
  }

  /// Call after success (or when the user abandons the flow): the next intent gets a fresh key.
  void complete() {
    _key = null;
    _fingerprint = null;
  }

  String? get current => _key;
}
