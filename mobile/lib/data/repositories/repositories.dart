import '../../core/money.dart';
import '../../domain/models/models.dart';
import '../api/api_client.dart';
import '../storage/token_storage.dart';

Map<String, dynamic> _map(Object? data) => (data as Map).cast<String, dynamic>();

class AuthRepository {
  AuthRepository(this._api);
  final ApiClient _api;

  Future<void> register({required String phone, required String password, required String fullName, String? email}) =>
      _api.post(
        '/api/v1/auth/register',
        auth: false,
        body: {'phone': phone, 'password': password, 'fullName': fullName, 'email': ?email},
        parse: (_) {},
      );

  /// Returns the access + refresh token pair, ready to store.
  Future<StoredSession> login({required String phone, required String password}) => _api.post(
    '/api/v1/auth/login',
    auth: false,
    body: {'phone': phone, 'password': password},
    parse: (d) => StoredSession.fromAuthJson(_map(d), phone: phone),
  );

  /// Trades the stored refresh token for a new pair (single-flight inside ApiClient).
  Future<RefreshResult> refreshSession() => _api.refreshSession();

  /// Revokes this device's refresh token on the server. Always 200, even for an unknown token.
  Future<void> logout(String refreshToken) =>
      _api.post('/api/v1/auth/logout', auth: false, body: {'refreshToken': refreshToken}, parse: (_) {});

  /// Revokes the refresh tokens of every device; returns how many sessions were ended.
  Future<int> logoutAll() =>
      _api.post('/api/v1/auth/logout-all', parse: (d) => (_map(d)['revokedSessions'] as num).toInt());

  Future<void> setPin({String? currentPin, required String newPin}) =>
      _api.post('/api/v1/auth/pin', body: {'currentPin': ?currentPin, 'newPin': newPin}, parse: (_) {});
}

class WalletRepository {
  WalletRepository(this._api);
  final ApiClient _api;

  Future<Wallet> myWallet() => _api.get('/api/v1/wallet', parse: (d) => Wallet.fromJson(_map(d)));

  /// Keyset pagination: pass the previous page's nextCursor to get older entries.
  Future<HistoryPage> history({String? cursor, int limit = 20}) => _api.get(
    '/api/v1/wallet/transactions',
    query: {'limit': limit, 'cursor': cursor},
    parse: (d) => HistoryPage.fromJson(_map(d)),
  );

  Future<QrPayload> myQr({Money? amount, String? note}) => _api.get(
    '/api/v1/wallet/qr',
    query: {'amount': amount?.toApi(), 'note': note},
    parse: (d) => QrPayload.fromJson(_map(d)),
  );

  Future<QrVerification> verifyQr(String payload) =>
      _api.post('/api/v1/wallet/qr/verify', body: {'payload': payload}, parse: (d) => QrVerification.fromJson(_map(d)));
}

/// Money-moving calls. Every one takes the caller's idempotency key (see IntentKey).
class PaymentRepository {
  PaymentRepository(this._api);
  final ApiClient _api;

  Future<TransferResult> transfer({
    required String idempotencyKey,
    required String receiverPhone,
    required Money amount,
    required String pin,
    String? otp,
    String? description,
    Money? expectedFee,
  }) => _api.post(
    '/api/v1/transfers',
    idempotencyKey: idempotencyKey,
    body: {
      'receiverPhone': receiverPhone,
      'amount': amount.toApi(), // exact decimal as a string, never a double
      'pin': pin,
      'otp': ?otp,
      if (description != null && description.isNotEmpty) 'description': description,
      // The fee the user saw; if the server would charge another one it answers FEE_CHANGED.
      'expectedFee': ?expectedFee?.toApi(),
    },
    parse: (d) => TransferResult.fromJson(_map(d)),
  );

  /// Read-only estimate (no lock, nothing reserved). [type]: TRANSFER, CASH_IN or CASH_OUT.
  Future<FeeQuote> quoteFee({required String type, required Money amount}) => _api.get(
    '/api/v1/fees/quote',
    query: {'type': type, 'amount': amount.toApi()},
    parse: (d) => FeeQuote.fromJson(_map(d)),
  );

  Future<OtpChallenge> requestTransferOtp({required String receiverPhone, required Money amount}) => _api.post(
    '/api/v1/otp/request',
    body: {'purpose': 'TRANSFER', 'receiverPhone': receiverPhone, 'amount': amount.toApi()},
    parse: (d) => OtpChallenge.fromJson(_map(d)),
  );

  /// Creating a schedule has its own purpose: a TRANSFER code (one payment) is refused there.
  Future<OtpChallenge> requestScheduleOtp({required String receiverPhone, required Money amount}) => _api.post(
    '/api/v1/otp/request',
    body: {'purpose': 'SCHEDULE', 'receiverPhone': receiverPhone, 'amount': amount.toApi()},
    parse: (d) => OtpChallenge.fromJson(_map(d)),
  );

  Future<OtpChallenge> requestCashOutOtp({required Money amount}) => _api.post(
    '/api/v1/otp/request',
    body: {'purpose': 'CASH_OUT', 'amount': amount.toApi()},
    parse: (d) => OtpChallenge.fromJson(_map(d)),
  );

  Future<CashResult> cashIn({
    required String idempotencyKey,
    required Money amount,
    String? description,
    Money? expectedFee,
  }) => _api.post(
    '/api/v1/wallet/cash-in',
    idempotencyKey: idempotencyKey,
    body: {
      'amount': amount.toApi(),
      if (description != null && description.isNotEmpty) 'description': description,
      'expectedFee': ?expectedFee?.toApi(),
    },
    parse: (d) => CashResult.fromJson(_map(d)),
  );

  /// Above the server's threshold an OTP is required too (OTP_REQUIRED, then requestCashOutOtp).
  Future<CashResult> cashOut({
    required String idempotencyKey,
    required Money amount,
    required String pin,
    String? otp,
    Money? expectedFee,
  }) => _api.post(
    '/api/v1/wallet/cash-out',
    idempotencyKey: idempotencyKey,
    body: {'amount': amount.toApi(), 'pin': pin, 'otp': ?otp, 'expectedFee': ?expectedFee?.toApi()},
    parse: (d) => CashResult.fromJson(_map(d)),
  );
}

/// Scheduled / recurring transfers (Task 19). PIN (and OTP for large amounts) only at creation:
/// later runs are a standing authorization, executed by the server.
class ScheduleRepository {
  ScheduleRepository(this._api);
  final ApiClient _api;

  Future<List<ScheduledTransfer>> list() => _api.get(
    '/api/v1/scheduled-transfers',
    parse: (d) => (d as List).map((e) => ScheduledTransfer.fromJson((e as Map).cast<String, dynamic>())).toList(),
  );

  Future<ScheduledTransfer> create({
    required String idempotencyKey,
    required ScheduleDraft draft,
    required String pin,
    String? otp,
  }) => _api.post(
    '/api/v1/scheduled-transfers',
    idempotencyKey: idempotencyKey,
    body: {
      'receiverPhone': draft.receiverPhone,
      'amount': draft.amount.toApi(),
      'scheduleType': draft.recurring ? 'RECURRING' : 'ONCE',
      if (!draft.recurring) 'runAt': draft.runAt!.toUtc().toIso8601String(),
      if (draft.recurring) 'cron': draft.cron,
      'maxRuns': ?draft.maxRuns,
      if (draft.description != null && draft.description!.isNotEmpty) 'description': draft.description,
      'pin': pin,
      'otp': ?otp,
    },
    parse: (d) => ScheduledTransfer.fromJson(_map(d)),
  );

  /// action: pause / resume / cancel.
  Future<ScheduledTransfer> change({required String idempotencyKey, required String id, required String action}) =>
      _api.post(
        '/api/v1/scheduled-transfers/$id/$action',
        idempotencyKey: idempotencyKey,
        parse: (d) => ScheduledTransfer.fromJson(_map(d)),
      );
}
