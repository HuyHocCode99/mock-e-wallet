import 'dart:convert';

import 'package:mock_wallet/core/money.dart';
import 'package:mock_wallet/data/api/api_client.dart';
import 'package:mock_wallet/data/api/api_error.dart';
import 'package:mock_wallet/data/repositories/repositories.dart';
import 'package:mock_wallet/data/storage/token_storage.dart';
import 'package:mock_wallet/domain/models/models.dart';

/// Unsigned JWT with the claims the app reads (the app never verifies signatures).
String fakeJwt({String sub = 'user-1', String role = 'USER', Duration validFor = const Duration(minutes: 15)}) {
  String b64(Object o) => base64Url.encode(utf8.encode(jsonEncode(o))).replaceAll('=', '');
  final exp = DateTime.now().add(validFor).millisecondsSinceEpoch ~/ 1000;
  return '${b64({'alg': 'HS256'})}.${b64({'sub': sub, 'role': role, 'exp': exp})}.sig';
}

/// A stored session as login/refresh would produce it.
StoredSession session({String phone = '0912345678', Duration accessValidFor = const Duration(minutes: 15)}) =>
    StoredSession(
      token: fakeJwt(validFor: accessValidFor),
      refreshToken: 'rt-${DateTime.now().microsecondsSinceEpoch}',
      refreshExpiresAt: DateTime.now().add(const Duration(days: 7)),
      phone: phone,
    );

const timeout = ApiError(status: 0, code: 'TIMEOUT', detail: 'Request timed out');

TransferResult transferResult(Money amount) => TransferResult(
  transactionId: '7b0f3a4e-0000-4000-8000-000000000001',
  amount: amount,
  receiverPhone: '0912345678',
  balanceAfter: Money.dong(1000000),
  description: null,
  completedAt: '2026-11-03T08:00:00Z',
);

/// Records every idempotency key; each call pops the next scripted outcome
/// (an ApiError to throw, or anything else = success).
class FakePayments implements PaymentRepository {
  FakePayments(this.script);

  final List<Object?> script;
  final List<String> keys = [];
  final List<String?> otps = [];
  final List<Money?> expectedFees = [];

  @override
  Future<TransferResult> transfer({
    required String idempotencyKey,
    required String receiverPhone,
    required Money amount,
    required String pin,
    String? otp,
    String? description,
    Money? expectedFee,
  }) async {
    keys.add(idempotencyKey);
    otps.add(otp);
    expectedFees.add(expectedFee);
    final next = script.removeAt(0);
    if (next is ApiError) throw next;
    return transferResult(amount);
  }

  final List<String> quotedTypes = [];

  /// Same shape as the backend default (V3): TRANSFER 0.1% from 10M, min 10,000, max 30,000.
  @override
  Future<FeeQuote> quoteFee({required String type, required Money amount}) async {
    quotedTypes.add(type);
    var fee = Money.zero;
    if (type == 'TRANSFER' && !(amount < Money.dong(10000000))) {
      final dong = int.parse(amount.groupedInteger().replaceAll('.', ''));
      fee = Money.dong((dong ~/ 1000).clamp(10000, 30000));
    }
    return FeeQuote(amount: amount, fee: fee, total: amount + fee);
  }

  @override
  Future<OtpChallenge> requestTransferOtp({required String receiverPhone, required Money amount}) async =>
      const OtpChallenge(expiresInSeconds: 300, sentTo: '091****678');

  @override
  Future<OtpChallenge> requestScheduleOtp({required String receiverPhone, required Money amount}) async =>
      const OtpChallenge(expiresInSeconds: 300, sentTo: '091****678');

  @override
  dynamic noSuchMethod(Invocation invocation) => throw UnimplementedError(invocation.memberName.toString());
}

HistoryItem historyItem(int i) => HistoryItem(
  entryId: 'e$i',
  transactionId: 't$i',
  type: 'TRANSFER',
  status: 'COMPLETED',
  incoming: i.isEven,
  amount: Money.dong(1000 * (i + 1)),
  balanceAfter: Money.dong(500000),
  counterparty: '091****678',
  description: 'Giao dịch số $i',
  createdAt: '2026-11-03T08:00:00Z',
);

/// Two pages of history: 20 items + cursor "c1", then 5 items and no more.
class FakeWallet implements WalletRepository {
  FakeWallet({this.balance = '1250000.0000'});

  final String balance;
  final List<String?> cursors = [];

  @override
  Future<Wallet> myWallet() async =>
      Wallet(walletId: 'w1', currency: 'VND', balance: Money.parse(balance), status: 'ACTIVE');

  @override
  Future<HistoryPage> history({String? cursor, int limit = 20}) async {
    cursors.add(cursor);
    if (cursor == null) {
      return HistoryPage(items: [for (var i = 0; i < 20; i++) historyItem(i)], nextCursor: 'c1', hasMore: true);
    }
    return HistoryPage(items: [for (var i = 20; i < 25; i++) historyItem(i)], nextCursor: null, hasMore: false);
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => throw UnimplementedError(invocation.memberName.toString());
}

/// Register/login always succeed; records the PINs that were set and the tokens logged out.
class FakeAuth implements AuthRepository {
  FakeAuth({this.refreshResult = RefreshResult.ok, this.storage});

  /// What a refresh returns; on `ok` a fresh pair is written to [storage], like ApiClient does.
  final RefreshResult refreshResult;
  final TokenStorage? storage;
  final List<String> pinsSet = [];
  final List<String> loggedOut = [];
  int refreshCalls = 0;

  @override
  Future<void> register({
    required String phone,
    required String password,
    required String fullName,
    String? email,
  }) async {}

  @override
  Future<StoredSession> login({required String phone, required String password}) async => session(phone: phone);

  @override
  Future<RefreshResult> refreshSession() async {
    refreshCalls++;
    final current = await storage?.read();
    if (refreshResult == RefreshResult.ok && current != null) await storage!.save(session(phone: current.phone));
    if (refreshResult == RefreshResult.rejected) await storage?.clear();
    return refreshResult;
  }

  @override
  Future<void> logout(String refreshToken) async => loggedOut.add(refreshToken);

  @override
  Future<void> setPin({String? currentPin, required String newPin}) async => pinsSet.add(newPin);

  @override
  dynamic noSuchMethod(Invocation invocation) => throw UnimplementedError(invocation.memberName.toString());
}
