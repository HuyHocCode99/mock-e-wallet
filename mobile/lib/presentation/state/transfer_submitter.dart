import '../../core/money.dart';
import '../../data/repositories/repositories.dart';
import '../../domain/models/models.dart';
import 'intent_key.dart';

/// Owns the idempotency key of one transfer form. Plain Dart, so it is unit-tested directly.
class TransferSubmitter {
  TransferSubmitter(this._payments);

  final PaymentRepository _payments;
  final IntentKey _intent = IntentKey();

  String? get currentKey => _intent.current;

  /// Same receiver + amount + note => same key, whether this is the first tap, a double tap,
  /// a retry after a timeout, or the second call carrying the OTP.
  Future<TransferResult> submit({
    required String receiverPhone,
    required Money amount,
    required String pin,
    String? otp,
    String? description,
    Money? expectedFee,
  }) async {
    // The fee is NOT part of the intent: after FEE_CHANGED the user confirms the same transfer
    // (same key) with the new fee; the server never processed the refused attempt.
    final key = _intent.keyFor('$receiverPhone|${amount.toApi()}|${description ?? ''}');
    final result = await _payments.transfer(
      idempotencyKey: key,
      receiverPhone: receiverPhone,
      amount: amount,
      pin: pin,
      otp: otp,
      description: description,
      expectedFee: expectedFee,
    );
    _intent.complete();
    return result;
  }

  Future<OtpChallenge> requestOtp({required String receiverPhone, required Money amount}) =>
      _payments.requestTransferOtp(receiverPhone: receiverPhone, amount: amount);

  Future<Money> quoteFee(Money amount) async => (await _payments.quoteFee(type: 'TRANSFER', amount: amount)).fee;

  void reset() => _intent.complete();
}
