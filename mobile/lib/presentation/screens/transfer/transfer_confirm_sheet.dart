import 'dart:async';

import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

import '../../../core/format.dart';
import '../../../core/money.dart';
import '../../../data/api/api_error.dart';
import '../../../domain/models/models.dart';
import '../../state/transfer_submitter.dart';
import '../../widgets/pin_pad.dart';

enum _Step { pin, otp }

/// Confirmation flow: PIN -> (OTP if the server answers OTP_REQUIRED) -> pops with the result.
/// Every call goes through the same [TransferSubmitter], hence the same idempotency key:
/// retrying after a timeout or sending the OTP never creates a second transfer.
class TransferConfirmSheet extends StatefulWidget {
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
  State<TransferConfirmSheet> createState() => _TransferConfirmSheetState();
}

class _TransferConfirmSheetState extends State<TransferConfirmSheet> {
  _Step _step = _Step.pin;
  String _pin = '';
  String _otp = '';
  bool _busy = false;
  ApiError? _error;
  int _errorTick = 0;
  OtpChallenge? _challenge;
  int _secondsLeft = 0;
  Timer? _timer;

  @override
  void dispose() {
    _timer?.cancel();
    super.dispose();
  }

  void _startCountdown(int seconds) {
    _timer?.cancel();
    setState(() => _secondsLeft = seconds);
    _timer = Timer.periodic(const Duration(seconds: 1), (t) {
      if (!mounted) return t.cancel();
      setState(() => _secondsLeft = (_secondsLeft - 1).clamp(0, 1 << 20));
      if (_secondsLeft == 0) t.cancel();
    });
  }

  /// The OTP typed earlier stays valid until it expires, even if we went back to fix the PIN.
  String? get _otpToSend => _otp.length == 6 && _secondsLeft > 0 ? _otp : null;

  Future<void> _submit() async {
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final result = await widget.submitter.submit(
        receiverPhone: widget.receiverPhone,
        amount: widget.amount,
        pin: _pin,
        otp: _otpToSend,
        description: widget.note,
      );
      if (mounted) Navigator.of(context).pop(result);
    } on ApiError catch (e) {
      if (!mounted) return;
      if (e.code == 'OTP_REQUIRED') {
        await _requestOtp();
        return;
      }
      setState(() {
        _error = e;
        _errorTick++;
        if (e.code == 'INVALID_PIN' || e.code == 'TOO_MANY_ATTEMPTS' || e.code == 'PIN_NOT_SET') {
          // The backend checks the PIN BEFORE the OTP: a wrong PIN does not burn the OTP,
          // so _otp is kept and sent again with the corrected PIN.
          _pin = '';
          _step = _Step.pin;
        } else if (e.code.startsWith('OTP_')) {
          _otp = '';
          _step = _Step.otp;
        }
        // outcomeUnknown (timeout/network): keep PIN/OTP so "Thử lại" resends the SAME request.
      });
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _requestOtp() async {
    setState(() {
      _busy = true;
      _error = null;
      _otp = '';
    });
    try {
      final challenge = await widget.submitter.requestOtp(receiverPhone: widget.receiverPhone, amount: widget.amount);
      if (!mounted) return;
      setState(() {
        _challenge = challenge;
        _step = _Step.otp;
      });
      _startCountdown(challenge.expiresInSeconds);
    } on ApiError catch (e) {
      if (mounted) setState(() => _error = e);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  void _goSetPin() {
    final router = GoRouter.of(context);
    Navigator.of(context).pop();
    router.push('/pin');
  }

  void _onDigits(String value) {
    setState(() {
      if (_step == _Step.pin) {
        _pin = value;
      } else {
        _otp = value;
      }
      _error = null;
    });
    if (value.length == 6) _submit();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final value = _step == _Step.pin ? _pin : _otp;
    final mm = (_secondsLeft ~/ 60).toString().padLeft(2, '0');
    final ss = (_secondsLeft % 60).toString().padLeft(2, '0');

    return PopScope(
      canPop: !_busy, // never close the sheet while a money request is in flight
      child: SingleChildScrollView(
        // short screens: scroll instead of overflow
        padding: const EdgeInsets.fromLTRB(20, 0, 20, 20),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text('Xác nhận chuyển tiền', style: theme.textTheme.titleLarge, textAlign: TextAlign.center),
            const SizedBox(height: 16),
            Container(
              padding: const EdgeInsets.all(16),
              decoration: BoxDecoration(
                color: scheme.surfaceContainerHighest.withValues(alpha: 0.5),
                borderRadius: BorderRadius.circular(20),
              ),
              child: Column(
                children: [
                  Text(widget.amount.format(), style: theme.textTheme.headlineMedium?.copyWith(color: scheme.primary)),
                  const SizedBox(height: 10),
                  _row(context, 'Người nhận', formatPhone(widget.receiverPhone)),
                  if (widget.note != null) _row(context, 'Lời nhắn', widget.note!),
                  _row(context, 'Phí', switch (widget.fee) {
                    null => 'Tính khi xác nhận',
                    final f when f.isZero => 'Miễn phí',
                    final f => f.format(),
                  }),
                  if (widget.fee != null && widget.fee!.isPositive)
                    _row(context, 'Tổng trừ', (widget.amount + widget.fee!).format()),
                ],
              ),
            ),
            const SizedBox(height: 18),
            Text(
              _step == _Step.pin ? 'Nhập mã PIN giao dịch' : 'Nhập mã OTP',
              textAlign: TextAlign.center,
              style: theme.textTheme.titleMedium,
            ),
            if (_step == _Step.otp && _challenge != null) ...[
              const SizedBox(height: 4),
              Text(
                _secondsLeft > 0 ? 'Đã gửi tới ${_challenge!.sentTo} · hết hạn sau $mm:$ss' : 'Mã đã hết hạn',
                textAlign: TextAlign.center,
                style: theme.textTheme.bodySmall?.copyWith(color: scheme.onSurfaceVariant),
              ),
            ],
            const SizedBox(height: 16),
            PinDots(filled: value.length, errorTick: _errorTick, error: _error != null),
            SizedBox(
              height: 64,
              child: Center(
                child: _busy
                    ? const SizedBox(width: 24, height: 24, child: CircularProgressIndicator(strokeWidth: 2.6))
                    : _error != null
                    ? Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Text(
                            _error!.message,
                            textAlign: TextAlign.center,
                            style: TextStyle(color: scheme.error),
                          ),
                          if (_error!.outcomeUnknown)
                            TextButton.icon(
                              onPressed: _submit, // same PIN/OTP, same idempotency key
                              icon: const Icon(Icons.refresh_rounded),
                              label: const Text('Thử lại'),
                            )
                          else if (_error!.code == 'PIN_NOT_SET')
                            TextButton(onPressed: _goSetPin, child: const Text('Tạo mã PIN ngay'))
                          else if (_step == _Step.otp &&
                              (_error!.code == 'OTP_EXPIRED' || _error!.code == 'OTP_ALREADY_USED'))
                            TextButton(onPressed: _requestOtp, child: const Text('Gửi lại mã OTP')),
                        ],
                      )
                    : _step == _Step.otp && _secondsLeft == 0
                    ? TextButton(onPressed: _requestOtp, child: const Text('Gửi lại mã OTP'))
                    : const SizedBox.shrink(),
              ),
            ),
            NumberPad(value: value, onChanged: _onDigits, enabled: !_busy),
          ],
        ),
      ),
    );
  }

  Widget _row(BuildContext context, String label, String value) {
    final theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: Row(
        children: [
          Text(label, style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant)),
          const Spacer(),
          Flexible(
            child: Text(
              value,
              textAlign: TextAlign.end,
              style: theme.textTheme.bodyMedium?.copyWith(fontWeight: FontWeight.w600),
            ),
          ),
        ],
      ),
    );
  }
}
