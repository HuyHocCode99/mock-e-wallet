import 'package:dio/dio.dart';

import '../../core/jwt.dart';
import '../storage/token_storage.dart';
import 'api_error.dart';

/// Outcome of a refresh: `ok` = new pair stored; `rejected` = log in again (storage cleared);
/// `network` = could not reach the server, the session is kept for a later try.
enum RefreshResult { ok, rejected, network }

/// The ONE way the app talks to the backend.
/// - An interceptor attaches `Authorization: Bearer <jwt>` (unless auth: false).
/// - Responses are unwrapped from {code, message, data}; failures become [ApiError].
/// - An access token that is expired (or about to be) is renewed with the refresh token BEFORE the
///   call; a 401 `TOKEN_EXPIRED` (clock skew) triggers one refresh and one retry.
/// - A 401 that survives that means the session is over: storage is cleared and [onUnauthorized]
///   sends the user back to the login screen. 403 is NOT a logout.
class ApiClient {
  ApiClient({required String baseUrl, required this._storage, required this._onUnauthorized, Dio? dio})
    : _dio =
          dio ??
          Dio(
            BaseOptions(
              baseUrl: baseUrl,
              connectTimeout: const Duration(seconds: 10),
              receiveTimeout: const Duration(seconds: 20),
              sendTimeout: const Duration(seconds: 10),
              contentType: Headers.jsonContentType,
              responseType: ResponseType.json,
            ),
          ) {
    _dio.interceptors.add(
      InterceptorsWrapper(
        onRequest: (options, handler) async {
          if (options.extra['auth'] != false) {
            final session = await _storage.read();
            if (session != null) options.headers['Authorization'] = 'Bearer ${session.token}';
          }
          handler.next(options);
        },
      ),
    );
  }

  final Dio _dio;
  final TokenStorage _storage;
  final void Function() _onUnauthorized;
  Future<RefreshResult>? _refreshing;

  /// Renew this early so a token does not expire between the check and the server.
  static const _expiryMargin = Duration(seconds: 30);

  Future<T> get<T>(String path, {Map<String, Object?>? query, required T Function(Object? data) parse}) =>
      _send(() => _dio.get<Object?>(path, queryParameters: _clean(query)), parse: parse, auth: true);

  /// [idempotencyKey] is sent as X-Idempotency-Key. The caller must REUSE it when retrying the same action.
  Future<T> post<T>(
    String path, {
    Object? body,
    String? idempotencyKey,
    bool auth = true,
    required T Function(Object? data) parse,
  }) => _send(
    () => _dio.post<Object?>(
      path,
      data: body,
      options: Options(extra: {'auth': auth}, headers: {'X-Idempotency-Key': ?idempotencyKey}),
    ),
    parse: parse,
    auth: auth,
  );

  /// Single-flight: when several calls find an expired token at once, only ONE /refresh is sent
  /// and the others wait for it. N refreshes with the same single-use token would make all but the
  /// first look like a stolen-token reuse.
  Future<RefreshResult> refreshSession() => _refreshing ??= _doRefresh().whenComplete(() => _refreshing = null);

  Future<RefreshResult> _doRefresh() async {
    final session = await _storage.read();
    if (session == null || !session.canRefresh) return RefreshResult.rejected;
    try {
      final response = await _dio.post<Object?>(
        '/api/v1/auth/refresh',
        data: {'refreshToken': session.refreshToken},
        options: Options(extra: {'auth': false}),
      );
      final data = (response.data as Map)['data'] as Map;
      await _storage.save(StoredSession.fromAuthJson(data.cast<String, dynamic>(), phone: session.phone));
      return RefreshResult.ok;
    } on DioException catch (e) {
      // 401 = revoked, expired or reused: log in again. Anything else (offline, 429, 5xx): keep it.
      if (e.response?.statusCode == 401) {
        await _storage.clear();
        return RefreshResult.rejected;
      }
      return RefreshResult.network;
    }
  }

  Future<T> _send<T>(
    Future<Response<Object?>> Function() call, {
    required T Function(Object? data) parse,
    required bool auth,
  }) async {
    if (auth) await _refreshIfExpiring();
    Response<Object?> response;
    try {
      response = await call();
    } on DioException catch (e) {
      response = await _recover(e, call, auth);
    }
    final body = response.data;
    return parse(body is Map ? body['data'] : null);
  }

  /// Returns the retried response after a refresh, or throws the final [ApiError].
  Future<Response<Object?>> _recover(DioException e, Future<Response<Object?>> Function() call, bool auth) async {
    var error = ApiError.fromDio(e);
    if (error.status == 401 && auth && error.code == 'TOKEN_EXPIRED') {
      // The first attempt was rejected by the security filter, before any controller ran: a write
      // retried here carries the same X-Idempotency-Key and body, so it is still safe.
      final refreshed = await refreshSession();
      if (refreshed == RefreshResult.network) {
        throw const ApiError(status: 0, code: 'NETWORK_ERROR', detail: 'Cannot refresh the session');
      }
      if (refreshed == RefreshResult.ok) {
        try {
          return await call();
        } on DioException catch (retry) {
          error = ApiError.fromDio(retry);
        }
      }
    }
    if (error.status == 401 && auth) {
      await _storage.clear();
      _onUnauthorized();
    }
    throw error;
  }

  Future<void> _refreshIfExpiring() async {
    final session = await _storage.read();
    if (session == null || !session.canRefresh) return;
    final claims = JwtClaims.decode(session.token);
    if (claims == null || !claims.expiresAt.isAfter(DateTime.now().add(_expiryMargin))) {
      await refreshSession(); // on failure the call goes out anyway and the 401 path decides
    }
  }

  static Map<String, Object?>? _clean(Map<String, Object?>? query) {
    if (query == null) return null;
    return {
      for (final e in query.entries)
        if (e.value != null && e.value.toString().isNotEmpty) e.key: e.value,
    };
  }
}
