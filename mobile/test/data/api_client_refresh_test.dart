import 'dart:async';
import 'dart:convert';
import 'dart:typed_data';

import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/data/api/api_client.dart';
import 'package:mock_wallet/data/api/api_error.dart';
import 'package:mock_wallet/data/storage/token_storage.dart';

import '../support/fakes.dart';

/// A tiny backend: GET /wallet needs a token it issued; POST /auth/refresh rotates the pair.
class FakeBackend implements HttpClientAdapter {
  final Set<String> validAccess = {};
  int refreshCalls = 0;
  int refreshStatus = 200; // 401 = revoked; 0 = network failure
  final List<String?> walletAuthHeaders = [];
  int _issued = 0;

  @override
  Future<ResponseBody> fetch(RequestOptions options, Stream<Uint8List>? requestStream, Future<void>? cancel) async {
    if (options.path == '/api/v1/auth/refresh') {
      refreshCalls++;
      await Future<void>.delayed(const Duration(milliseconds: 20)); // let parallel calls pile up
      if (refreshStatus == 0) {
        throw DioException.connectionError(requestOptions: options, reason: 'offline');
      }
      if (refreshStatus == 401) return _json(401, {'status': 401, 'code': 'REFRESH_TOKEN_INVALID'});
      _issued++;
      final access = fakeJwt(validFor: Duration(minutes: 15 + _issued)); // differs from older tokens
      validAccess.add(access);
      return _json(200, {
        'code': 'SUCCESS',
        'data': {
          'accessToken': access,
          'refreshToken': 'rt-new-$_issued',
          'refreshExpiresAt': DateTime.now().add(const Duration(days: 7)).toUtc().toIso8601String(),
        },
      });
    }
    final auth = options.headers['Authorization'] as String?;
    walletAuthHeaders.add(auth);
    if (auth == null || !validAccess.contains(auth.substring('Bearer '.length))) {
      return _json(401, {'status': 401, 'code': 'TOKEN_EXPIRED'});
    }
    return _json(200, {
      'code': 'SUCCESS',
      'data': {'ok': true},
    });
  }

  ResponseBody _json(int status, Object body) => ResponseBody.fromString(
    jsonEncode(body),
    status,
    headers: {
      Headers.contentTypeHeader: [Headers.jsonContentType],
    },
  );

  @override
  void close({bool force = false}) {}
}

void main() {
  late FakeBackend backend;
  late InMemoryTokenStorage storage;
  late ApiClient api;
  late int unauthorized;

  setUp(() {
    backend = FakeBackend();
    storage = InMemoryTokenStorage();
    unauthorized = 0;
    final dio = Dio(BaseOptions(baseUrl: 'http://backend.test'))..httpClientAdapter = backend;
    api = ApiClient(baseUrl: 'http://backend.test', storage: storage, onUnauthorized: () => unauthorized++, dio: dio);
  });

  Future<bool> getWallet() => api.get('/api/v1/wallet', parse: (d) => (d as Map)['ok'] as bool);

  test('expired access token: refreshed BEFORE the call, the call carries the new token', () async {
    await storage.save(session(accessValidFor: const Duration(minutes: -1)));

    expect(await getWallet(), isTrue);

    expect(backend.refreshCalls, 1);
    expect(backend.walletAuthHeaders, hasLength(1), reason: 'no wasted 401 round trip');
    final stored = (await storage.read())!;
    expect(stored.refreshToken, 'rt-new-1', reason: 'the rotated refresh token replaces the old one');
    expect(stored.phone, '0912345678');
  });

  test('401 TOKEN_EXPIRED on 3 parallel calls: ONE refresh, every call retried once and succeeds', () async {
    await storage.save(session()); // looks valid locally (clock skew), but the server rejects it

    final results = await Future.wait([getWallet(), getWallet(), getWallet()]);

    expect(results, [true, true, true]);
    expect(backend.refreshCalls, 1, reason: 'single-flight: a 2nd refresh with the same token looks like reuse');
    expect(backend.walletAuthHeaders, hasLength(6));
    expect(unauthorized, 0);
  });

  test('refresh rejected (revoked/reused): session wiped, user sent to login', () async {
    backend.refreshStatus = 401;
    await storage.save(session(accessValidFor: const Duration(minutes: -1)));

    await expectLater(getWallet(), throwsA(isA<ApiError>().having((e) => e.status, 'status', 401)));

    expect(await storage.read(), isNull);
    expect(unauthorized, 1);
  });

  test('refresh fails offline: session KEPT (the token may still be valid), error is a network one', () async {
    backend.refreshStatus = 0;
    await storage.save(session());

    await expectLater(getWallet(), throwsA(isA<ApiError>().having((e) => e.isNetwork, 'isNetwork', isTrue)));

    expect(await storage.read(), isNotNull);
    expect(unauthorized, 0);
  });

  test('a session saved before refresh tokens existed: no refresh attempt, plain logout on 401', () async {
    await storage.save(
      StoredSession(
        token: fakeJwt(validFor: const Duration(minutes: -1)),
        phone: '0912345678',
      ),
    );

    await expectLater(getWallet(), throwsA(isA<ApiError>()));

    expect(backend.refreshCalls, 0);
    expect(await storage.read(), isNull);
    expect(unauthorized, 1);
  });
}
