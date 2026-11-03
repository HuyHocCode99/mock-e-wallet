import 'package:dio/dio.dart';

import '../storage/token_storage.dart';
import 'api_error.dart';

/// The ONE way the app talks to the backend.
/// - An interceptor attaches `Authorization: Bearer <jwt>` (unless auth: false).
/// - Responses are unwrapped from {code, message, data}; failures become [ApiError].
/// - A 401 on an authenticated call means the session is over: storage is cleared and
///   [onUnauthorized] sends the user back to the login screen. 403 is NOT a logout.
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

  Future<T> _send<T>(
    Future<Response<Object?>> Function() call, {
    required T Function(Object? data) parse,
    required bool auth,
  }) async {
    try {
      final response = await call();
      final body = response.data;
      return parse(body is Map ? body['data'] : null);
    } on DioException catch (e) {
      final error = ApiError.fromDio(e);
      if (error.status == 401 && auth) {
        await _storage.clear();
        _onUnauthorized();
      }
      throw error;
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
