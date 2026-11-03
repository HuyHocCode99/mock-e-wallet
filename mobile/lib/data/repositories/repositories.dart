import '../../core/money.dart';
import '../../domain/models/models.dart';
import '../api/api_client.dart';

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

  /// Returns the access token.
  Future<String> login({required String phone, required String password}) => _api.post(
    '/api/v1/auth/login',
    auth: false,
    body: {'phone': phone, 'password': password},
    parse: (d) => _map(d)['accessToken'] as String,
  );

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
  }) => _api.post(
    '/api/v1/transfers',
    idempotencyKey: idempotencyKey,
    body: {
      'receiverPhone': receiverPhone,
      'amount': amount.toApi(), // exact decimal as a string, never a double
      'pin': pin,
      'otp': ?otp,
      if (description != null && description.isNotEmpty) 'description': description,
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

  Future<CashResult> cashIn({required String idempotencyKey, required Money amount, String? description}) => _api.post(
    '/api/v1/wallet/cash-in',
    idempotencyKey: idempotencyKey,
    body: {'amount': amount.toApi(), if (description != null && description.isNotEmpty) 'description': description},
    parse: (d) => CashResult.fromJson(_map(d)),
  );

  Future<CashResult> cashOut({required String idempotencyKey, required Money amount, required String pin}) => _api.post(
    '/api/v1/wallet/cash-out',
    idempotencyKey: idempotencyKey,
    body: {'amount': amount.toApi(), 'pin': pin},
    parse: (d) => CashResult.fromJson(_map(d)),
  );
}
