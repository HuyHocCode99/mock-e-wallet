import 'package:flutter/foundation.dart';

/// Backend address, configurable at build/run time:
///   flutter run --dart-define=API_BASE_URL=http://192.168.1.10:8080
///
/// Defaults: the Android emulator reaches the host machine through 10.0.2.2
/// ("localhost" inside the emulator is the emulator itself); Linux desktop and
/// web use localhost. A real phone needs the computer's LAN IP.
class AppConfig {
  AppConfig._();

  static const String _fromDefine = String.fromEnvironment('API_BASE_URL');

  static String get apiBaseUrl {
    if (_fromDefine.isNotEmpty) return _fromDefine;
    if (!kIsWeb && defaultTargetPlatform == TargetPlatform.android) {
      return 'http://10.0.2.2:8080';
    }
    return 'http://localhost:8080';
  }
}
