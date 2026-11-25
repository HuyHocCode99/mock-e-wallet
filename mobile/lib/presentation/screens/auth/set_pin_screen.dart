import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../data/api/api_error.dart';
import '../../state/providers.dart';
import '../../widgets/common.dart';
import '../../widgets/pin_pad.dart';

enum _Step { current, newPin, confirm }

/// Set the transaction PIN (right after registering, or when the server says PIN_NOT_SET)
/// or change it ([change] = true: asks the current PIN first).
class SetPinScreen extends ConsumerStatefulWidget {
  const SetPinScreen({super.key, required this.change});
  final bool change;

  @override
  ConsumerState<SetPinScreen> createState() => _SetPinScreenState();
}

class _SetPinScreenState extends ConsumerState<SetPinScreen> {
  late _Step _step = widget.change ? _Step.current : _Step.newPin;
  String _value = '';
  String _current = '';
  String _newPin = '';
  bool _busy = false;
  String? _error;
  int _errorTick = 0;

  String get _title => switch (_step) {
    _Step.current => 'Nhập mã PIN hiện tại',
    _Step.newPin => widget.change ? 'Tạo mã PIN mới' : 'Tạo mã PIN giao dịch',
    _Step.confirm => 'Nhập lại mã PIN',
  };

  String get _hint => switch (_step) {
    _Step.current => 'Để xác nhận đây là bạn',
    _Step.newPin => '6 chữ số, dùng để xác nhận chuyển tiền và rút tiền. Tránh 123456, 000000…',
    _Step.confirm => 'Nhập lại đúng 6 chữ số vừa tạo',
  };

  void _fail(String message, _Step backTo) {
    setState(() {
      _error = message;
      _errorTick++;
      _value = '';
      _step = backTo;
    });
  }

  Future<void> _onChanged(String value) async {
    setState(() {
      _value = value;
      _error = null;
    });
    if (value.length < 6) return;

    switch (_step) {
      case _Step.current:
        _current = value;
        setState(() {
          _step = _Step.newPin;
          _value = '';
        });
      case _Step.newPin:
        _newPin = value;
        setState(() {
          _step = _Step.confirm;
          _value = '';
        });
      case _Step.confirm:
        if (value != _newPin) {
          _fail('Hai lần nhập không khớp. Tạo lại mã PIN.', _Step.newPin);
          return;
        }
        await _save();
    }
  }

  /// Leaves the first-time PIN step. The redirect only FORCES /pin while needsPin is true;
  /// it does not move the user away from /pin afterwards, so navigate explicitly.
  void _finishFirstTime({required bool skipped}) {
    final auth = ref.read(authControllerProvider.notifier);
    skipped ? auth.pinSkipped() : auth.pinConfigured();
    context.go('/home');
  }

  Future<void> _save() async {
    setState(() => _busy = true);
    try {
      await ref.read(authRepositoryProvider).setPin(currentPin: widget.change ? _current : null, newPin: _newPin);
      if (!mounted) return;
      showAppSnack(context, widget.change ? 'Đã đổi mã PIN' : 'Đã tạo mã PIN giao dịch');
      final auth = ref.read(authControllerProvider);
      if (auth is SignedIn && auth.needsPin) {
        _finishFirstTime(skipped: false);
      } else {
        ref.read(authControllerProvider.notifier).pinConfigured();
        context.pop();
      }
    } on ApiError catch (e) {
      if (!mounted) return;
      switch (e.code) {
        case 'INVALID_PIN':
          _fail(e.message, _Step.current);
        case 'WEAK_PIN':
          _fail(e.message, _Step.newPin);
        default:
          _fail(e.message, widget.change ? _Step.current : _Step.newPin);
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final text = Theme.of(context).textTheme;
    final auth = ref.watch(authControllerProvider);
    final firstTime = auth is SignedIn && auth.needsPin;
    return Scaffold(
      appBar: AppBar(
        title: Text(widget.change ? 'Đổi mã PIN' : 'Mã PIN giao dịch'),
        automaticallyImplyLeading: !firstTime,
        actions: [
          if (firstTime)
            TextButton(onPressed: _busy ? null : () => _finishFirstTime(skipped: true), child: const Text('Để sau')),
        ],
      ),
      // Fills the screen on phones (keypad at the bottom) but scrolls on short windows instead of overflowing.
      body: SafeArea(
        child: LayoutBuilder(
          builder: (context, viewport) => SingleChildScrollView(
            child: ConstrainedBox(
              constraints: BoxConstraints(minHeight: viewport.maxHeight),
              child: IntrinsicHeight(
                child: Center(
                  child: ConstrainedBox(
                    constraints: const BoxConstraints(maxWidth: 420),
                    child: Padding(
                      padding: const EdgeInsets.all(24),
                      child: Column(
                        children: [
                          const SizedBox(height: 12),
                          Container(
                            width: 72,
                            height: 72,
                            decoration: BoxDecoration(
                              color: Theme.of(context).colorScheme.primaryContainer,
                              shape: BoxShape.circle,
                            ),
                            child: Icon(Icons.shield_rounded, size: 36, color: Theme.of(context).colorScheme.primary),
                          ),
                          const SizedBox(height: 20),
                          Text(_title, style: text.titleLarge),
                          const SizedBox(height: 8),
                          Text(
                            _hint,
                            textAlign: TextAlign.center,
                            style: text.bodyMedium?.copyWith(color: Theme.of(context).colorScheme.onSurfaceVariant),
                          ),
                          const SizedBox(height: 28),
                          PinDots(filled: _value.length, errorTick: _errorTick, error: _error != null),
                          SizedBox(
                            height: 48,
                            child: Center(
                              child: _busy
                                  ? const SizedBox(
                                      width: 22,
                                      height: 22,
                                      child: CircularProgressIndicator(strokeWidth: 2.4),
                                    )
                                  : Text(
                                      _error ?? '',
                                      textAlign: TextAlign.center,
                                      style: TextStyle(color: Theme.of(context).colorScheme.error),
                                    ),
                            ),
                          ),
                          const Spacer(),
                          NumberPad(value: _value, onChanged: _onChanged, enabled: !_busy),
                        ],
                      ),
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
