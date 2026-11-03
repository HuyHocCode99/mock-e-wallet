import 'package:dio/dio.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/data/api/api_error.dart';

DioException _withResponse(int status, Object? data, {Map<String, List<String>> headers = const {}}) {
  final req = RequestOptions(path: '/api/v1/transfers');
  return DioException.badResponse(
    statusCode: status,
    requestOptions: req,
    response: Response(requestOptions: req, statusCode: status, data: data, headers: Headers.fromMap(headers)),
  );
}

void main() {
  test('reads a ProblemDetail: code, detail, field errors, Retry-After', () {
    final e = ApiError.fromDio(
      _withResponse(
        429,
        {
          'status': 429,
          'title': 'Too Many Requests',
          'detail': 'Try later',
          'code': 'TOO_MANY_ATTEMPTS',
          'errors': {'pin': 'locked'},
        },
        headers: {
          'retry-after': ['1800'],
        },
      ),
    );
    expect(e.status, 429);
    expect(e.code, 'TOO_MANY_ATTEMPTS');
    expect(e.detail, 'Try later');
    expect(e.fieldErrors, {'pin': 'locked'});
    expect(e.retryAfterSeconds, 1800);
    expect(e.message, contains('30 phút'));
    expect(e.outcomeUnknown, isFalse);
  });

  test('a 4xx/5xx answer means the outcome is KNOWN (no blind retry)', () {
    final e = ApiError.fromDio(_withResponse(422, {'code': 'INSUFFICIENT_FUNDS', 'detail': 'x'}));
    expect(e.outcomeUnknown, isFalse);
    expect(e.message, isNot(contains('x')));
  });

  test('non-JSON error page (proxy) still becomes an ApiError', () {
    final e = ApiError.fromDio(_withResponse(502, '<html>Bad gateway</html>'));
    expect(e.code, 'HTTP_502');
    expect(e.status, 502);
  });

  test('no response: timeout and network errors are "outcome unknown"', () {
    final req = RequestOptions(path: '/x');
    final t = ApiError.fromDio(DioException.receiveTimeout(timeout: const Duration(seconds: 20), requestOptions: req));
    expect(t.code, 'TIMEOUT');
    expect(t.isNetwork, isTrue);
    expect(t.outcomeUnknown, isTrue);

    final n = ApiError.fromDio(DioException.connectionError(requestOptions: req, reason: 'refused'));
    expect(n.code, 'NETWORK_ERROR');
    expect(n.outcomeUnknown, isTrue);
  });
}
