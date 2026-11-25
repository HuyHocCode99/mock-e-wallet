import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../app/theme.dart';
import '../../../core/money.dart';
import '../../../data/api/api_error.dart';
import '../../../domain/models/models.dart';
import '../../state/intent_key.dart';
import '../../state/debounced_fee_quote.dart';
import '../../state/providers.dart';
import '../../widgets/common.dart';
import '../../widgets/secure_confirm_sheet.dart';

enum CashMode { cashIn, cashOut }

/// Simulated top-up from / withdrawal to a linked bank. Cash-out needs the PIN, cash-in does not
/// (the mock bank "authorizes" the debit on its side).
class CashScreen extends ConsumerStatefulWidget {
  const CashScreen({super.key, this.initialMode});
  final String? initialMode; // "in" | "out" from the home quick actions

  @override
  ConsumerState<CashScreen> createState() => _CashScreenState();
}

class _CashScreenState extends ConsumerState<CashScreen> with DebouncedFeeQuote {
  late CashMode _mode = _parse(widget.initialMode) ?? CashMode.cashIn;
  final _amount = TextEditingController();
  final _note = TextEditingController();
  final _intent = IntentKey(); // one key per (mode, amount, note), kept across retries
  bool _busy = false;
  ApiError? _error;

  static CashMode? _parse(String? m) => switch (m) {
    'in' => CashMode.cashIn,
    'out' => CashMode.cashOut,
    _ => null,
  };

  @override
  void didUpdateWidget(CashScreen old) {
    super.didUpdateWidget(old);
    final m = _parse(widget.initialMode);
    if (widget.initialMode != old.initialMode && m != null) _switch(m);
  }

  @override
  void dispose() {
    _amount.dispose();
    _note.dispose();
    super.dispose();
  }

  void _switch(CashMode m) => setState(() {
    _mode = m;
    _error = null;
  });

  Money? get _money => Money.fromUserInput(_amount.text);

  String _fingerprint(Money amount) => '${_mode.name}|${amount.toApi()}|${_note.text.trim()}';

  String get _type => _mode == CashMode.cashIn ? 'CASH_IN' : 'CASH_OUT';

  Future<void> _submit() async {
    final amount = _money!;
    final fee = ref.read(feeQuoteProvider((type: _type, amount: amount))).value?.fee;
    final payments = ref.read(paymentRepositoryProvider);
    final key = _intent.keyFor(_fingerprint(amount));
    CashResult? result;

    if (_mode == CashMode.cashIn) {
      setState(() {
        _busy = true;
        _error = null;
      });
      try {
        final note = _note.text.trim();
        result = await payments.cashIn(
          idempotencyKey: key,
          amount: amount,
          description: note.isEmpty ? null : note,
          expectedFee: fee,
        );
      } on ApiError catch (e) {
        // FEE_CHANGED: nothing was charged; the new quote is shown and the user taps again (same key).
        if (e.code == 'FEE_CHANGED') ref.invalidate(feeQuoteProvider);
        if (mounted) setState(() => _error = e); // same key on retry: outcomeUnknown is safe to resend
      } finally {
        if (mounted) setState(() => _busy = false);
      }
    } else {
      setState(() => _error = null);
      result = await showModalBottomSheet<CashResult>(
        context: context,
        useRootNavigator: true, // above the shell's bottom navigation bar
        isScrollControlled: true,
        useSafeArea: true,
        builder: (_) => SecureConfirmSheet<CashResult>(
          title: 'Xác nhận rút tiền',
          headline: amount.format(),
          initialFee: fee,
          rows: (f) => [
            ('Về', 'Ngân hàng liên kết'),
            ('Phí', feeLabel(f)),
            if (f != null && f.isPositive) ('Tổng trừ', (amount + f).format()),
          ],
          // Same key for every call of this sheet: retry, OTP round trip, new attempt after FEE_CHANGED.
          submit: (pin, otp, expectedFee) =>
              payments.cashOut(idempotencyKey: key, amount: amount, pin: pin, otp: otp, expectedFee: expectedFee),
          requestOtp: () => payments.requestCashOutOtp(amount: amount),
          requote: () async => (await payments.quoteFee(type: 'CASH_OUT', amount: amount)).fee,
        ),
      );
      if (mounted) ref.invalidate(feeQuoteProvider);
    }

    if (result == null || !mounted) return;
    _intent.complete();
    refreshWallet(ref);
    _amount.clear();
    _note.clear();
    setState(() {});
    await showModalBottomSheet<void>(
      context: context,
      useRootNavigator: true, // above the shell's bottom navigation bar
      useSafeArea: true,
      builder: (_) => _DoneSheet(result: result!),
    );
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final wallet = ref.watch(walletProvider).value;
    final balance = wallet?.balance;
    final money = _money;
    final isIn = _mode == CashMode.cashIn;
    final quote = feeQuote(_type, money);
    final fee = quote?.value?.fee;
    String? amountError;
    if (_amount.text.isNotEmpty && (money == null || !money.isPositive)) amountError = 'Số tiền không hợp lệ';
    if (!isIn && money != null && balance != null && money > balance) {
      amountError = 'Vượt quá số dư (${balance.format()})';
    } else if (!isIn && money != null && balance != null && fee != null && money + fee > balance) {
      amountError = 'Không đủ số dư cho cả phí: cần ${(money + fee).format()}';
    }
    final valid = money != null && money.isPositive && amountError == null && !(quote?.isLoading ?? true);

    return Scaffold(
      appBar: AppBar(title: const Text('Nạp / Rút tiền')),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
          children: [
            SegmentedButton<CashMode>(
              segments: const [
                ButtonSegment(value: CashMode.cashIn, icon: Icon(Icons.south_west_rounded), label: Text('Nạp tiền')),
                ButtonSegment(value: CashMode.cashOut, icon: Icon(Icons.north_east_rounded), label: Text('Rút tiền')),
              ],
              selected: {_mode},
              showSelectedIcon: false,
              onSelectionChanged: _busy ? null : (s) => _switch(s.first),
            ),
            const SizedBox(height: 16),
            _BankCard(isIn: isIn),
            const SizedBox(height: 16),
            Card(
              child: Padding(
                padding: const EdgeInsets.all(18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    SectionTitle(
                      isIn ? 'Số tiền nạp' : 'Số tiền rút',
                      trailing: balance == null
                          ? null
                          : Text('Số dư: ${balance.format()}', style: theme.textTheme.bodySmall),
                    ),
                    const SizedBox(height: 12),
                    AmountField(
                      controller: _amount,
                      enabled: !_busy,
                      errorText: amountError,
                      onChanged: (_) => setState(() {
                        _error = null;
                        amountChanged(_money);
                      }),
                    ),
                    const SizedBox(height: 12),
                    QuickAmounts(
                      onSelected: (m) => setState(() {
                        _amount.text = m.groupedInteger();
                        amountChanged(m, immediate: true);
                      }),
                    ),
                    if (quote != null) ...[
                      const SizedBox(height: 12),
                      FeeSummary(quote: quote, totalLabel: isIn ? 'Tổng thanh toán' : 'Tổng trừ'),
                    ],
                    if (isIn) ...[
                      const SizedBox(height: 18),
                      TextField(
                        controller: _note,
                        enabled: !_busy,
                        maxLength: 100,
                        decoration: const InputDecoration(
                          labelText: 'Ghi chú (không bắt buộc)',
                          prefixIcon: Icon(Icons.edit_note_rounded),
                        ),
                      ),
                    ],
                  ],
                ),
              ),
            ),
            if (_error != null) ...[
              const SizedBox(height: 14),
              ErrorBanner(
                message: _error!.message,
                // A timeout may have succeeded on the server: resending with the SAME key is safe.
                onRetry: _error!.outcomeUnknown ? _submit : null,
              ),
            ],
            const SizedBox(height: 20),
            PrimaryButton(
              label: isIn ? 'Nạp tiền' : 'Tiếp tục',
              icon: isIn ? Icons.add_card_rounded : Icons.lock_rounded,
              loading: _busy,
              onPressed: valid && wallet != null ? _submit : null,
            ),
          ],
        ),
      ),
    );
  }
}

class _BankCard extends StatelessWidget {
  const _BankCard({required this.isIn});
  final bool isIn;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Row(
          children: [
            Container(
              width: 48,
              height: 48,
              decoration: BoxDecoration(
                gradient: const LinearGradient(colors: [AppColors.teal, AppColors.brand]),
                borderRadius: BorderRadius.circular(14),
              ),
              child: const Icon(Icons.account_balance_rounded, color: Colors.white),
            ),
            const SizedBox(width: 14),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    isIn ? 'Nạp từ' : 'Rút về',
                    style: theme.textTheme.bodySmall?.copyWith(color: scheme.onSurfaceVariant),
                  ),
                  Text('Ngân hàng liên kết', style: theme.textTheme.titleMedium),
                ],
              ),
            ),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
              decoration: BoxDecoration(color: scheme.secondaryContainer, borderRadius: BorderRadius.circular(99)),
              child: Text('Mô phỏng', style: theme.textTheme.labelSmall?.copyWith(color: scheme.onSecondaryContainer)),
            ),
          ],
        ),
      ),
    );
  }
}

class _DoneSheet extends StatelessWidget {
  const _DoneSheet({required this.result});
  final CashResult result;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final isIn = result.type == 'CASH_IN';
    return Padding(
      padding: const EdgeInsets.fromLTRB(24, 0, 24, 24),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Container(
            width: 76,
            height: 76,
            decoration: const BoxDecoration(color: AppColors.income, shape: BoxShape.circle),
            child: const Icon(Icons.check_rounded, color: Colors.white, size: 44),
          ),
          const SizedBox(height: 16),
          Text(isIn ? 'Nạp tiền thành công' : 'Rút tiền thành công', style: theme.textTheme.titleLarge),
          const SizedBox(height: 6),
          Text(
            result.amount.format(),
            style: theme.textTheme.headlineMedium?.copyWith(color: theme.colorScheme.primary),
          ),
          const SizedBox(height: 6),
          if (result.fee.isPositive) ...[
            Text('Phí: ${result.fee.format()}', style: theme.textTheme.bodyMedium),
            const SizedBox(height: 2),
          ],
          Text('Số dư mới: ${result.balanceAfter.format()}', style: theme.textTheme.bodyMedium),
          const SizedBox(height: 20),
          SizedBox(
            width: double.infinity,
            child: FilledButton(onPressed: () => Navigator.of(context).pop(), child: const Text('Xong')),
          ),
        ],
      ),
    );
  }
}
