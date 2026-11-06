import 'dart:async';

import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

import '../../core/money.dart';
import '../../data/api/api_error.dart';
import '../../domain/models/models.dart';
import 'pin_pad.dart';

enum _Step { pin, otp }

/// Confirmation of a money action: PIN -> (OTP if the server answers OTP_REQUIRED) -> pops with
/// the result. Used by transfers, withdrawals and new scheduled transfers.
///
/// The caller's [submit] captures ITS idempotency key, so every call from this sheet (a retry
/// after a timeout, the second call carrying the OTP, a new attempt after FEE_CHANGED) is the
/// SAME request for the server: it can never create a second transaction.
///
/// Fees: [initialFee] is the quote the user saw, sent back as expectedFee. If the server would
/// charge another fee it refuses (FEE_CHANGED); the sheet then asks [requote] for the new fee,
/// shows it and waits for the PIN again. The OTP typed before stays valid (the backend lets the
/// same key reuse it), so the user does not need a new code.
class SecureConfirmSheet<T> extends StatefulWidget {
  const SecureConfirmSheet({
    super.key,
    required this.title,
    required this.headline,
    required this.rows,
    required this.submit,
    this.requestOtp,
    this.initialFee,
    this.requote,
  });

  final String title;
  final String headline;

  /// Summary rows for the current fee (null = unknown: the server computes it).
  final List<(String, String)> Function(Money? fee) rows;
  final Future<T> Function(String pin, String? otp, Money? expectedFee) submit;

  /// null: this action never needs an OTP.
  final Future<OtpChallenge> Function()? requestOtp;
  final Money? initialFee;
  final Future<Money> Function()? requote;

  @override
  State<SecureConfirmSheet<T>> createState() => _SecureConfirmSheetState<T>();
}

class _SecureConfirmSheetState<T> extends State<SecureConfirmSheet<T>> {
  _Step _step = _Step.pin;
  String _pin = '';
  String _otp = '';
  bool _busy = false;
  ApiError? _error;
  int _errorTick = 0;
  OtpChallenge? _challenge;
  int _secondsLeft = 0;
  Timer? _timer;
  late Money? _fee = widget.initialFee;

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
      final result = await widget.submit(_pin, _otpToSend, _fee);
      if (mounted) Navigator.of(context).pop(result);
    } on ApiError catch (e) {
      if (!mounted) return;
      if (e.code == 'OTP_REQUIRED' && widget.requestOtp != null) {
        await _requestOtp();
        return;
      }
      if (e.code == 'FEE_CHANGED') {
        await _refreshFee(e);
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
        } else if (!e.outcomeUnknown) {
          _pin = '';
        }
        // outcomeUnknown (timeout/network): keep PIN/OTP so "Thử lại" resends the SAME request.
      });
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  /// FEE_CHANGED: nothing was charged. Show the new fee and ask for the PIN again.
  Future<void> _refreshFee(ApiError e) async {
    Money? fresh;
    try {
      fresh = await widget.requote?.call();
    } on ApiError {
      fresh = null; // unknown: the next attempt sends no expectedFee, the server applies its fee
    }
    if (!mounted) return;
    setState(() {
      _fee = fresh;
      _error = e;
      _errorTick++;
      _pin = '';
      _step = _Step.pin;
    });
  }

  Future<void> _requestOtp() async {
    setState(() {
      _busy = true;
      _error = null;
      _otp = '';
    });
    try {
      final challenge = await widget.requestOtp!();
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
            Text(widget.title, style: theme.textTheme.titleLarge, textAlign: TextAlign.center),
            const SizedBox(height: 16),
            SummaryBox(headline: widget.headline, rows: widget.rows(_fee)),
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
}

/// Fee row text: null = the server computes it at confirmation.
String feeLabel(Money? fee) => switch (fee) {
  null => 'Tính khi xác nhận',
  final f when f.isZero => 'Miễn phí',
  final f => f.format(),
};

/// Grey summary box used at the top of confirmation sheets.
class SummaryBox extends StatelessWidget {
  const SummaryBox({super.key, required this.headline, required this.rows});

  final String headline;
  final List<(String, String)> rows;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return Container(
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: scheme.surfaceContainerHighest.withValues(alpha: 0.5),
        borderRadius: BorderRadius.circular(20),
      ),
      child: Column(
        children: [
          Text(headline, style: theme.textTheme.headlineMedium?.copyWith(color: scheme.primary)),
          const SizedBox(height: 10),
          for (final (label, value) in rows)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 3),
              child: Row(
                children: [
                  Text(label, style: theme.textTheme.bodyMedium?.copyWith(color: scheme.onSurfaceVariant)),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Text(
                      value,
                      textAlign: TextAlign.end,
                      style: theme.textTheme.bodyMedium?.copyWith(fontWeight: FontWeight.w600),
                    ),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }
}
