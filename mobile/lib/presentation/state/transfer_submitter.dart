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
  }) async {
    final key = _intent.keyFor('$receiverPhone|${amount.toApi()}|${description ?? ''}');
    final result = await _payments.transfer(
      idempotencyKey: key,
      receiverPhone: receiverPhone,
      amount: amount,
      pin: pin,
      otp: otp,
      description: description,
    );
    _intent.complete();
    return result;
  }

  Future<OtpChallenge> requestOtp({required String receiverPhone, required Money amount}) =>
      _payments.requestTransferOtp(receiverPhone: receiverPhone, amount: amount);

  void reset() => _intent.complete();
}
