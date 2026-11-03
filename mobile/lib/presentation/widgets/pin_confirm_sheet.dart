import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

import '../../data/api/api_error.dart';
import 'pin_pad.dart';

/// Bottom sheet that asks for the PIN, runs [action] with it and pops with the result.
/// The caller builds [action] with ITS idempotency key, so "Thử lại" after a timeout
/// sends the same request again instead of a new one.
class PinConfirmSheet<T> extends StatefulWidget {
  const PinConfirmSheet({super.key, required this.title, required this.summary, required this.action});

  final String title;
  final Widget summary;
  final Future<T> Function(String pin) action;

  @override
  State<PinConfirmSheet<T>> createState() => _PinConfirmSheetState<T>();
}

class _PinConfirmSheetState<T> extends State<PinConfirmSheet<T>> {
  String _pin = '';
  bool _busy = false;
  ApiError? _error;
  int _errorTick = 0;

  Future<void> _submit() async {
    setState(() {
      _busy = true;
      _error = null;
    });
    try {
      final result = await widget.action(_pin);
      if (mounted) Navigator.of(context).pop(result);
    } on ApiError catch (e) {
      if (!mounted) return;
      setState(() {
        _error = e;
        _errorTick++;
        if (!e.outcomeUnknown) _pin = ''; // unknown outcome: keep the PIN for an identical retry
      });
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  void _goSetPin() {
    final router = GoRouter.of(context);
    Navigator.of(context).pop();
    router.push('/pin');
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return PopScope(
      canPop: !_busy,
      child: SingleChildScrollView(
        // short screens: scroll instead of overflow
        padding: const EdgeInsets.fromLTRB(20, 0, 20, 20),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(widget.title, style: theme.textTheme.titleLarge, textAlign: TextAlign.center),
            const SizedBox(height: 16),
            widget.summary,
            const SizedBox(height: 18),
            Text('Nhập mã PIN giao dịch', textAlign: TextAlign.center, style: theme.textTheme.titleMedium),
            const SizedBox(height: 16),
            PinDots(filled: _pin.length, errorTick: _errorTick, error: _error != null),
            SizedBox(
              height: 64,
              child: Center(
                child: _busy
                    ? const SizedBox(width: 24, height: 24, child: CircularProgressIndicator(strokeWidth: 2.6))
                    : _error == null
                    ? const SizedBox.shrink()
                    : Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Text(
                            _error!.message,
                            textAlign: TextAlign.center,
                            style: TextStyle(color: scheme.error),
                          ),
                          if (_error!.outcomeUnknown)
                            TextButton.icon(
                              onPressed: _submit,
                              icon: const Icon(Icons.refresh_rounded),
                              label: const Text('Thử lại'),
                            )
                          else if (_error!.code == 'PIN_NOT_SET')
                            TextButton(onPressed: _goSetPin, child: const Text('Tạo mã PIN ngay')),
                        ],
                      ),
              ),
            ),
            NumberPad(
              value: _pin,
              enabled: !_busy,
              onChanged: (v) {
                setState(() {
                  _pin = v;
                  _error = null;
                });
                if (v.length == 6) _submit();
              },
            ),
          ],
        ),
      ),
    );
  }
}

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
