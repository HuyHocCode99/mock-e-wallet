import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../app/theme.dart';
import '../../core/money.dart';
import '../../domain/models/models.dart';

/// Main call-to-action. While [loading] it is DISABLED (onPressed null) and shows a spinner:
/// a double tap cannot send the same request twice.
class PrimaryButton extends StatelessWidget {
  const PrimaryButton({super.key, required this.label, required this.onPressed, this.loading = false, this.icon});

  final String label;
  final VoidCallback? onPressed;
  final bool loading;
  final IconData? icon;

  @override
  Widget build(BuildContext context) {
    return FilledButton(
      onPressed: loading ? null : onPressed,
      child: AnimatedSwitcher(
        duration: const Duration(milliseconds: 200),
        child: loading
            ? const SizedBox(
                key: ValueKey('loading'),
                width: 22,
                height: 22,
                child: CircularProgressIndicator(strokeWidth: 2.6, color: Colors.white),
              )
            : Row(
                key: const ValueKey('label'),
                mainAxisSize: MainAxisSize.min,
                children: [
                  if (icon != null) ...[Icon(icon, size: 20), const SizedBox(width: 8)],
                  Text(label),
                ],
              ),
      ),
    );
  }
}

class ErrorBanner extends StatelessWidget {
  const ErrorBanner({super.key, required this.message, this.onRetry, this.retryLabel = 'Thử lại'});

  final String message;
  final VoidCallback? onRetry;
  final String retryLabel;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Container(
      padding: const EdgeInsets.fromLTRB(14, 12, 8, 12),
      decoration: BoxDecoration(color: scheme.errorContainer, borderRadius: BorderRadius.circular(16)),
      child: Row(
        children: [
          Icon(Icons.error_outline_rounded, color: scheme.onErrorContainer),
          const SizedBox(width: 10),
          Expanded(
            child: Text(message, style: TextStyle(color: scheme.onErrorContainer, height: 1.35)),
          ),
          if (onRetry != null)
            TextButton(
              onPressed: onRetry,
              child: Text(
                retryLabel,
                style: TextStyle(color: scheme.onErrorContainer, fontWeight: FontWeight.w700),
              ),
            ),
        ],
      ),
    );
  }
}

class BrandLogo extends StatelessWidget {
  const BrandLogo({super.key, this.size = 72});
  final double size;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: size,
      height: size,
      decoration: BoxDecoration(
        gradient: AppColors.brandGradient,
        borderRadius: BorderRadius.circular(size * 0.32),
        boxShadow: [
          BoxShadow(color: AppColors.brand.withValues(alpha: 0.35), blurRadius: 24, offset: const Offset(0, 10)),
        ],
      ),
      child: Icon(Icons.account_balance_wallet_rounded, color: Colors.white, size: size * 0.5),
    );
  }
}

/// Groups digits while typing: "1250000" -> "1.250.000". Digits only (VND has no decimals in the UI).
class ThousandsInputFormatter extends TextInputFormatter {
  @override
  TextEditingValue formatEditUpdate(TextEditingValue oldValue, TextEditingValue newValue) {
    final digits = newValue.text.replaceAll(RegExp(r'\D'), '');
    if (digits.isEmpty) return const TextEditingValue();
    final trimmed = digits.length > 15 ? digits.substring(0, 15) : digits;
    final money = Money.fromUserInput(trimmed);
    final text = money == null ? '' : money.groupedInteger();
    return TextEditingValue(
      text: text,
      selection: TextSelection.collapsed(offset: text.length),
    );
  }
}

/// Big amount field with "₫" suffix and live grouping.
class AmountField extends StatelessWidget {
  const AmountField({
    super.key,
    required this.controller,
    this.label = 'Số tiền',
    this.onChanged,
    this.errorText,
    this.enabled = true,
  });

  final TextEditingController controller;
  final String label;
  final ValueChanged<String>? onChanged;
  final String? errorText;
  final bool enabled;

  @override
  Widget build(BuildContext context) {
    return TextField(
      controller: controller,
      enabled: enabled,
      keyboardType: TextInputType.number,
      inputFormatters: [ThousandsInputFormatter()],
      onChanged: onChanged,
      style: Theme.of(context).textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w700),
      decoration: InputDecoration(
        labelText: label,
        hintText: '0',
        errorText: errorText,
        suffixText: '₫',
        prefixIcon: const Icon(Icons.payments_rounded),
      ),
    );
  }
}

class QuickAmounts extends StatelessWidget {
  const QuickAmounts({
    super.key,
    required this.onSelected,
    this.values = const [50000, 100000, 200000, 500000, 1000000],
  });

  final ValueChanged<Money> onSelected;
  final List<int> values;

  @override
  Widget build(BuildContext context) {
    return Wrap(
      spacing: 8,
      runSpacing: 8,
      children: [
        for (final v in values)
          ActionChip(label: Text(Money.dong(v).format(symbol: false)), onPressed: () => onSelected(Money.dong(v))),
      ],
    );
  }
}

class SectionTitle extends StatelessWidget {
  const SectionTitle(this.text, {super.key, this.trailing});
  final String text;
  final Widget? trailing;

  @override
  Widget build(BuildContext context) {
    return Row(
      children: [
        Expanded(child: Text(text, style: Theme.of(context).textTheme.titleMedium)),
        ?trailing,
      ],
    );
  }
}

void showAppSnack(BuildContext context, String message, {bool error = false}) {
  final scheme = Theme.of(context).colorScheme;
  ScaffoldMessenger.of(context)
    ..hideCurrentSnackBar()
    ..showSnackBar(SnackBar(content: Text(message), backgroundColor: error ? scheme.error : null));
}

/// Fee line under an amount field: "Đang tính phí…", "Miễn phí", or "Phí … · Tổng …".
/// [quote] is null when there is no valid amount yet.
class FeeSummary extends StatelessWidget {
  const FeeSummary({super.key, required this.quote, this.totalLabel = 'Tổng trừ'});

  final AsyncValue<FeeQuote>? quote;
  final String totalLabel;

  @override
  Widget build(BuildContext context) {
    final q = quote;
    if (q == null) return const SizedBox.shrink();
    final theme = Theme.of(context);
    final muted = theme.textTheme.bodySmall?.copyWith(color: theme.colorScheme.onSurfaceVariant);
    Widget line(IconData icon, Color color, String text, {TextStyle? style}) => Row(
      children: [
        Icon(icon, size: 16, color: color),
        const SizedBox(width: 6),
        Expanded(child: Text(text, style: style ?? muted)),
      ],
    );
    return switch (q) {
      AsyncData(:final value) when value.isFree => line(
        Icons.check_circle_rounded,
        AppColors.income,
        'Miễn phí giao dịch',
      ),
      AsyncData(:final value) => line(
        Icons.receipt_long_rounded,
        theme.colorScheme.primary,
        'Phí ${value.fee.format()} · $totalLabel ${value.total.format()}',
        style: theme.textTheme.bodySmall?.copyWith(fontWeight: FontWeight.w600),
      ),
      AsyncError() => line(
        Icons.info_outline_rounded,
        theme.colorScheme.onSurfaceVariant,
        'Chưa tính được phí: phí thực tế hiện ở bước xác nhận',
      ),
      _ => line(Icons.hourglass_top_rounded, theme.colorScheme.onSurfaceVariant, 'Đang tính phí…'),
    };
  }
}
