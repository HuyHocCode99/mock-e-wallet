import 'package:flutter/material.dart';

import '../../../core/format.dart';
import '../../../core/money.dart';
import '../../../domain/models/models.dart';
import '../../state/transfer_submitter.dart';
import '../../widgets/secure_confirm_sheet.dart';

/// Transfer confirmation: PIN -> (OTP above the threshold) -> result. Every call goes through the
/// same [TransferSubmitter], hence the same idempotency key (see SecureConfirmSheet).
class TransferConfirmSheet extends StatelessWidget {
  const TransferConfirmSheet({
    super.key,
    required this.submitter,
    required this.receiverPhone,
    required this.amount,
    this.fee,
    this.note,
  });

  final TransferSubmitter submitter;
  final String receiverPhone;
  final Money amount;

  /// Quoted fee; null if the quote failed (the server still computes and charges it).
  final Money? fee;
  final String? note;

  @override
  Widget build(BuildContext context) => SecureConfirmSheet<TransferResult>(
    title: 'Xác nhận chuyển tiền',
    headline: amount.format(),
    initialFee: fee,
    rows: (f) => [
      ('Người nhận', formatPhone(receiverPhone)),
      if (note != null) ('Lời nhắn', note!),
      ('Phí', feeLabel(f)),
      if (f != null && f.isPositive) ('Tổng trừ', (amount + f).format()),
    ],
    submit: (pin, otp, expectedFee) => submitter.submit(
      receiverPhone: receiverPhone,
      amount: amount,
      pin: pin,
      otp: otp,
      description: note,
      expectedFee: expectedFee,
    ),
    requestOtp: () => submitter.requestOtp(receiverPhone: receiverPhone, amount: amount),
    requote: () => submitter.quoteFee(amount),
  );
}
