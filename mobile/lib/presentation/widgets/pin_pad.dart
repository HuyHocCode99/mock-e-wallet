import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

/// 6 dots showing how many digits were typed. [errorTick] changes => the dots shake.
class PinDots extends StatelessWidget {
  const PinDots({super.key, required this.filled, this.length = 6, this.errorTick = 0, this.error = false});

  final int filled;
  final int length;
  final int errorTick;
  final bool error;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final color = error ? scheme.error : scheme.primary;
    return TweenAnimationBuilder<double>(
      key: ValueKey(errorTick),
      tween: Tween(begin: errorTick == 0 ? 1 : 0, end: 1),
      duration: const Duration(milliseconds: 420),
      builder: (context, t, child) =>
          Transform.translate(offset: Offset(math.sin(t * math.pi * 6) * 10 * (1 - t), 0), child: child),
      child: Row(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          for (var i = 0; i < length; i++)
            AnimatedContainer(
              duration: const Duration(milliseconds: 160),
              margin: const EdgeInsets.symmetric(horizontal: 9),
              width: 16,
              height: 16,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                color: i < filled ? color : Colors.transparent,
                border: Border.all(color: i < filled ? color : scheme.outlineVariant, width: 2),
              ),
            ),
        ],
      ),
    );
  }
}

/// Numeric keypad for PIN / OTP. Controlled: the parent owns [value].
/// Digits never go through the system keyboard (no autocorrect/clipboard suggestions).
class NumberPad extends StatelessWidget {
  const NumberPad({super.key, required this.value, required this.onChanged, this.maxLength = 6, this.enabled = true});

  final String value;
  final ValueChanged<String> onChanged;
  final int maxLength;
  final bool enabled;

  void _press(String digit) {
    if (!enabled || value.length >= maxLength) return;
    HapticFeedback.selectionClick();
    onChanged(value + digit);
  }

  void _backspace() {
    if (!enabled || value.isEmpty) return;
    HapticFeedback.selectionClick();
    onChanged(value.substring(0, value.length - 1));
  }

  @override
  Widget build(BuildContext context) {
    Widget key(String label) => _PadKey(enabled: enabled, onTap: () => _press(label), child: Text(label));
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        for (final row in const [
          ['1', '2', '3'],
          ['4', '5', '6'],
          ['7', '8', '9'],
        ])
          Row(children: [for (final d in row) Expanded(child: key(d))]),
        Row(
          children: [
            const Expanded(child: SizedBox(height: 64)),
            Expanded(child: key('0')),
            Expanded(
              child: _PadKey(
                enabled: enabled,
                onTap: _backspace,
                semanticsLabel: 'Xóa',
                child: const Icon(Icons.backspace_outlined),
              ),
            ),
          ],
        ),
      ],
    );
  }
}

class _PadKey extends StatelessWidget {
  const _PadKey({required this.onTap, required this.child, required this.enabled, this.semanticsLabel});

  final VoidCallback onTap;
  final Widget child;
  final bool enabled;
  final String? semanticsLabel;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.all(6),
      child: Material(
        color: theme.colorScheme.surfaceContainerHighest.withValues(alpha: 0.55),
        borderRadius: BorderRadius.circular(18),
        child: InkWell(
          borderRadius: BorderRadius.circular(18),
          onTap: enabled ? onTap : null,
          child: Semantics(
            label: semanticsLabel,
            button: true,
            child: SizedBox(
              height: 56,
              child: Center(
                child: DefaultTextStyle(
                  style: theme.textTheme.headlineSmall!.copyWith(
                    fontWeight: FontWeight.w600,
                    color: theme.colorScheme.onSurface,
                  ),
                  child: child,
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
