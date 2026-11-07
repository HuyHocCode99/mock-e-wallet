import 'package:dio/dio.dart';

/// Every failure of a backend call, built from the RFC 9457 ProblemDetail the backend returns
/// ({status, code, detail, errors}) or from a network problem.
class ApiError implements Exception {
  const ApiError({
    required this.status,
    required this.code,
    required this.detail,
    this.fieldErrors = const {},
    this.retryAfterSeconds,
  });

  /// HTTP status; 0 = no response at all (offline, timeout, server down).
  final int status;
  final String code;
  final String detail;
  final Map<String, String> fieldErrors;
  final int? retryAfterSeconds;

  bool get isNetwork => status == 0;

  /// True when the request may or may not have been processed (no response received):
  /// the UI must offer a retry WITH THE SAME idempotency key.
  bool get outcomeUnknown => code == 'TIMEOUT' || code == 'NETWORK_ERROR';

  factory ApiError.fromDio(DioException e) {
    final response = e.response;
    if (response == null) {
      final timeout =
          e.type == DioExceptionType.connectionTimeout ||
          e.type == DioExceptionType.receiveTimeout ||
          e.type == DioExceptionType.sendTimeout;
      return ApiError(
        status: 0,
        code: timeout ? 'TIMEOUT' : 'NETWORK_ERROR',
        detail: timeout ? 'Request timed out' : 'Cannot reach the server',
      );
    }
    final data = response.data;
    final retryAfter = int.tryParse(response.headers.value('retry-after') ?? '');
    if (data is Map && data['code'] is String) {
      final errors = <String, String>{};
      if (data['errors'] is Map) {
        (data['errors'] as Map).forEach((k, v) => errors['$k'] = '$v');
      }
      return ApiError(
        status: response.statusCode ?? 0,
        code: data['code'] as String,
        detail: (data['detail'] ?? data['title'] ?? 'Request failed').toString(),
        fieldErrors: errors,
        retryAfterSeconds: retryAfter,
      );
    }
    return ApiError(
      status: response.statusCode ?? 0,
      code: 'HTTP_${response.statusCode}',
      detail: response.statusMessage ?? 'Request failed',
      retryAfterSeconds: retryAfter,
    );
  }

  /// Friendly Vietnamese message for the UI (the backend detail is English and technical).
  String get message {
    switch (code) {
      case 'NETWORK_ERROR':
        return 'Không kết nối được máy chủ. Kiểm tra mạng rồi thử lại.';
      case 'TIMEOUT':
        return 'Máy chủ phản hồi chậm. Bấm "Thử lại": giao dịch sẽ không bị trừ tiền hai lần.';
      case 'INVALID_CREDENTIALS':
        return 'Số điện thoại hoặc mật khẩu không đúng.';
      case 'TOKEN_EXPIRED':
      case 'TOKEN_INVALID':
      case 'UNAUTHORIZED':
      case 'REFRESH_TOKEN_INVALID':
      case 'REFRESH_TOKEN_EXPIRED':
        return 'Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.';
      case 'TOO_MANY_ATTEMPTS':
        return 'Bạn đã thử sai quá nhiều lần. Thử lại sau ${_wait()}.';
      case 'ACCOUNT_NOT_ACTIVE':
        return 'Tài khoản đang bị khóa. Liên hệ hỗ trợ.';
      case 'PHONE_ALREADY_EXISTS':
        return 'Số điện thoại này đã được đăng ký.';
      case 'EMAIL_ALREADY_EXISTS':
        return 'Email này đã được sử dụng.';
      case 'INVALID_PIN':
        return detail.contains('required') ? 'Cần nhập PIN hiện tại.' : 'Mã PIN không đúng.';
      case 'PIN_NOT_SET':
        return 'Bạn chưa đặt mã PIN giao dịch.';
      case 'WEAK_PIN':
        return 'PIN quá dễ đoán (ví dụ 123456, 000000) hoặc trùng PIN cũ. Chọn PIN khác.';
      case 'OTP_REQUIRED':
        return 'Giao dịch lớn cần mã OTP.';
      case 'OTP_INVALID':
        return 'Mã OTP không đúng.';
      case 'OTP_EXPIRED':
        return 'Mã OTP đã hết hạn. Gửi lại mã mới.';
      case 'OTP_ALREADY_USED':
        return 'Mã OTP đã được dùng. Gửi lại mã mới.';
      case 'INSUFFICIENT_FUNDS':
        return 'Số dư không đủ để thực hiện giao dịch.';
      case 'LIMIT_EXCEEDED':
        return _limitMessage();
      case 'WALLET_NOT_ACTIVE':
        return 'Ví đang bị đóng băng hoặc đã đóng.';
      case 'WALLET_NOT_FOUND':
        return 'Không tìm thấy ví.';
      case 'INVALID_TRANSFER':
        if (detail.contains('yourself')) return 'Không thể tự chuyển tiền cho chính mình.';
        if (detail.contains('Receiver')) return 'Người nhận không tồn tại hoặc đang bị khóa.';
        return 'Giao dịch không hợp lệ.';
      case 'QR_INVALID':
        return 'Mã QR không hợp lệ hoặc đã bị chỉnh sửa.';
      case 'QR_EXPIRED':
        return 'Mã QR có số tiền này đã hết hạn. Nhờ người nhận tạo mã mới.';
      case 'DATA_CONFLICT':
        return 'Dữ liệu vừa được thay đổi ở nơi khác (ví dụ mã PIN đã được đổi). Kiểm tra lại rồi thử lại.';
      case 'FEE_CHANGED':
        return 'Phí giao dịch vừa thay đổi. Xem lại phí mới rồi xác nhận lại.';
      case 'SCHEDULE_LIMIT_REACHED':
        return 'Bạn đã có tối đa số lịch chuyển tiền đang hoạt động. Hủy bớt lịch cũ trước.';
      case 'INVALID_STATE_TRANSITION':
        return 'Không thể thực hiện với trạng thái hiện tại của lệnh.';
      case 'IDEMPOTENCY_KEY_REUSED':
        return 'Yêu cầu bị trùng với một giao dịch khác. Thử lại.';
      case 'RESOURCE_BUSY':
      case 'SERVICE_BUSY':
      case 'SECURITY_CHECK_UNAVAILABLE':
        return 'Hệ thống đang bận. Thử lại sau giây lát.';
      case 'VALIDATION_ERROR':
        return fieldErrors.isEmpty ? 'Dữ liệu không hợp lệ.' : 'Vui lòng kiểm tra lại các trường đã nhập.';
      default:
        return status >= 500 ? 'Có lỗi phía máy chủ. Thử lại sau.' : detail;
    }
  }

  /// The backend detail names the limit ("per-transaction", "daily", "monthly"); never a balance.
  String _limitMessage() {
    final d = detail.toLowerCase();
    if (d.contains('per-transaction')) return 'Số tiền vượt hạn mức cho một giao dịch. Hãy chia nhỏ số tiền.';
    if (d.contains('daily')) return 'Bạn đã chạm hạn mức giao dịch trong ngày. Thử lại vào ngày mai.';
    if (d.contains('monthly')) return 'Bạn đã chạm hạn mức giao dịch trong tháng.';
    return 'Giao dịch vượt hạn mức cho phép.';
  }

  String _wait() {
    final s = retryAfterSeconds;
    if (s == null) return 'ít phút';
    return s >= 60 ? '${(s / 60).ceil()} phút' : '$s giây';
  }

  @override
  String toString() => 'ApiError($status $code: $detail)';
}
