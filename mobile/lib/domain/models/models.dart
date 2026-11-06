import '../../core/money.dart';

/// DTOs mirroring the backend records. Money fields arrive as strings and become [Money].

class Wallet {
  const Wallet({required this.walletId, required this.currency, required this.balance, required this.status});

  final String walletId;
  final String currency;
  final Money balance;
  final String status; // ACTIVE / FROZEN / CLOSED

  bool get isActive => status == 'ACTIVE';

  factory Wallet.fromJson(Map<String, dynamic> j) => Wallet(
    walletId: j['walletId'] as String,
    currency: j['currency'] as String,
    balance: Money.parse(j['balance'] as String),
    status: j['status'] as String,
  );
}

class HistoryItem {
  const HistoryItem({
    required this.entryId,
    required this.transactionId,
    required this.type,
    required this.status,
    required this.incoming,
    required this.amount,
    required this.balanceAfter,
    required this.counterparty,
    required this.description,
    required this.createdAt,
  });

  final String entryId;
  final String transactionId;
  final String type; // CASH_IN / CASH_OUT / TRANSFER / REVERSAL
  final String status;
  final bool incoming; // direction IN (credit to my wallet)
  final Money amount;
  final Money balanceAfter;
  final String? counterparty; // "090****123" or LINKED_BANK
  final String? description;
  final String createdAt;

  factory HistoryItem.fromJson(Map<String, dynamic> j) => HistoryItem(
    entryId: j['entryId'] as String,
    transactionId: j['transactionId'] as String,
    type: j['type'] as String,
    status: j['status'] as String,
    incoming: j['direction'] == 'IN',
    amount: Money.parse(j['amount'] as String),
    balanceAfter: Money.parse(j['balanceAfter'] as String),
    counterparty: j['counterparty'] as String?,
    description: j['description'] as String?,
    createdAt: j['createdAt'] as String,
  );
}

class HistoryPage {
  const HistoryPage({required this.items, required this.nextCursor, required this.hasMore});

  final List<HistoryItem> items;
  final String? nextCursor;
  final bool hasMore;

  factory HistoryPage.fromJson(Map<String, dynamic> j) => HistoryPage(
    items: (j['items'] as List).map((e) => HistoryItem.fromJson(e as Map<String, dynamic>)).toList(),
    nextCursor: j['nextCursor'] as String?,
    hasMore: j['hasMore'] as bool,
  );
}

class TransferResult {
  TransferResult({
    required this.transactionId,
    required this.amount,
    required this.receiverPhone,
    required this.balanceAfter,
    required this.description,
    required this.completedAt,
    Money? fee,
    this.replayed = false,
  }) : fee = fee ?? Money.zero;

  final String transactionId;
  final Money amount;

  /// Paid by the sender ON TOP of [amount]; credited to the wallet's fee account.
  final Money fee;
  final String receiverPhone;
  final Money balanceAfter;
  final String? description;
  final String completedAt;
  final bool replayed;

  factory TransferResult.fromJson(Map<String, dynamic> j) => TransferResult(
    transactionId: j['transactionId'] as String,
    amount: Money.parse(j['amount'] as String),
    receiverPhone: j['receiverPhone'] as String,
    balanceAfter: Money.parse(j['senderBalanceAfter'] as String),
    description: j['description'] as String?,
    completedAt: j['completedAt'] as String,
    fee: _optionalMoney(j['feeAmount']),
  );
}

/// Older stored responses (idempotent replays) may not have the field.
Money _optionalMoney(Object? value) => value is String ? Money.parse(value) : Money.zero;

/// GET /api/v1/fees/quote: what a transaction would cost now. Only an estimate: the server
/// computes the fee again when the transaction is booked.
class FeeQuote {
  const FeeQuote({required this.amount, required this.fee, required this.total});

  final Money amount;
  final Money fee;

  /// amount + fee: what leaves the payer.
  final Money total;

  bool get isFree => fee.isZero;

  factory FeeQuote.fromJson(Map<String, dynamic> j) => FeeQuote(
    amount: Money.parse(j['amount'] as String),
    fee: Money.parse(j['fee'] as String),
    total: Money.parse(j['total'] as String),
  );
}

class CashResult {
  CashResult({
    required this.transactionId,
    required this.type,
    required this.amount,
    required this.balanceAfter,
    Money? fee,
  }) : fee = fee ?? Money.zero;

  final String transactionId;
  final String type;
  final Money amount;
  final Money fee;
  final Money balanceAfter;

  factory CashResult.fromJson(Map<String, dynamic> j) => CashResult(
    transactionId: j['transactionId'] as String,
    type: j['type'] as String,
    amount: Money.parse(j['amount'] as String),
    balanceAfter: Money.parse(j['balanceAfter'] as String),
    fee: _optionalMoney(j['feeAmount']),
  );
}

class OtpChallenge {
  const OtpChallenge({required this.expiresInSeconds, required this.sentTo});

  final int expiresInSeconds;
  final String sentTo;

  factory OtpChallenge.fromJson(Map<String, dynamic> j) =>
      OtpChallenge(expiresInSeconds: (j['expiresInSeconds'] as num).toInt(), sentTo: j['sentTo'] as String);
}

class QrPayload {
  const QrPayload({required this.payload, required this.receiverPhone, this.amount, this.note, this.expiresAt});

  final String payload;
  final String receiverPhone;
  final Money? amount;
  final String? note;

  /// Only a QR WITH an amount expires (signed by the server); a static QR never does.
  final String? expiresAt;

  factory QrPayload.fromJson(Map<String, dynamic> j) => QrPayload(
    payload: j['payload'] as String,
    receiverPhone: j['receiverPhone'] as String,
    amount: j['amount'] == null ? null : Money.parse(j['amount'] as String),
    note: j['note'] as String?,
    expiresAt: j['expiresAt'] as String?,
  );
}

/// A scanned QR after server-side signature check. Only a SUGGESTION for the transfer form:
/// the transfer itself is validated from scratch by the backend.
class QrVerification {
  const QrVerification({
    required this.receiverPhone,
    required this.receiverPhoneMasked,
    required this.receiverActive,
    this.amount,
    this.note,
    this.expiresAt,
  });

  final String receiverPhone;
  final String receiverPhoneMasked;
  final bool receiverActive;
  final Money? amount;
  final String? note;
  final String? expiresAt;

  factory QrVerification.fromJson(Map<String, dynamic> j) => QrVerification(
    receiverPhone: j['receiverPhone'] as String,
    receiverPhoneMasked: j['receiverPhoneMasked'] as String,
    receiverActive: j['receiverActive'] as bool,
    amount: j['amount'] == null ? null : Money.parse(j['amount'] as String),
    note: j['note'] as String?,
    expiresAt: j['expiresAt'] as String?,
  );
}

/// What the transfer form can be pre-filled with (from a QR or a quick action).
class TransferPrefill {
  const TransferPrefill({required this.receiverPhone, this.amount, this.note});

  final String receiverPhone;
  final Money? amount;
  final String? note;
}

/// A scheduled (ONCE) or recurring transfer of the signed-in user (Task 19).
class ScheduledTransfer {
  const ScheduledTransfer({
    required this.id,
    required this.scheduleType,
    required this.status,
    required this.receiverPhone,
    required this.amount,
    required this.nextRunAt,
    required this.runCount,
    required this.consecutiveFailures,
    this.cron,
    this.lastRunAt,
    this.endAt,
    this.maxRuns,
    this.lastError,
    this.description,
  });

  final String id;
  final String scheduleType; // ONCE / RECURRING
  final String status; // ACTIVE / PAUSED / COMPLETED / CANCELLED / FAILED
  final String? receiverPhone;
  final Money amount;
  final String? cron;
  final String nextRunAt;
  final String? lastRunAt;
  final String? endAt;
  final int runCount;
  final int? maxRuns;
  final int consecutiveFailures;
  final String? lastError;
  final String? description;

  bool get isRecurring => scheduleType == 'RECURRING';
  bool get isOpen => status == 'ACTIVE' || status == 'PAUSED';

  factory ScheduledTransfer.fromJson(Map<String, dynamic> j) => ScheduledTransfer(
    id: j['id'] as String,
    scheduleType: j['scheduleType'] as String,
    status: j['status'] as String,
    receiverPhone: j['receiverPhone'] as String?,
    amount: Money.parse(j['amount'] as String),
    cron: j['cron'] as String?,
    nextRunAt: j['nextRunAt'] as String,
    lastRunAt: j['lastRunAt'] as String?,
    endAt: j['endAt'] as String?,
    runCount: (j['runCount'] as num).toInt(),
    maxRuns: (j['maxRuns'] as num?)?.toInt(),
    consecutiveFailures: (j['consecutiveFailures'] as num?)?.toInt() ?? 0,
    lastError: j['lastError'] as String?,
    description: j['description'] as String?,
  );
}

/// What the user asks for when creating a schedule (PIN/OTP are added by the confirm sheet).
class ScheduleDraft {
  const ScheduleDraft({
    required this.receiverPhone,
    required this.amount,
    required this.recurring,
    this.runAt,
    this.cron,
    this.maxRuns,
    this.description,
  });

  final String receiverPhone;
  final Money amount;
  final bool recurring;

  /// ONCE: UTC instant, whole seconds.
  final DateTime? runAt;

  /// RECURRING: Spring 6-field cron, evaluated by the server in Asia/Ho_Chi_Minh.
  final String? cron;
  final int? maxRuns;
  final String? description;

  /// Same draft => same idempotency key (retries, OTP round trip).
  String get fingerprint =>
      '$receiverPhone|${amount.toApi()}|$recurring|${runAt?.toIso8601String()}|$cron|$maxRuns|${description ?? ''}';
}
