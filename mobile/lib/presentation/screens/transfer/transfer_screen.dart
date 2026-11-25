import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/format.dart';
import '../../../core/money.dart';
import '../../../domain/models/models.dart';
import '../../state/debounced_fee_quote.dart';
import '../../state/providers.dart';
import '../../state/transfer_submitter.dart';
import '../../widgets/common.dart';
import 'transfer_confirm_sheet.dart';

class TransferScreen extends ConsumerStatefulWidget {
  const TransferScreen({super.key, this.prefill});
  final TransferPrefill? prefill;

  @override
  ConsumerState<TransferScreen> createState() => _TransferScreenState();
}

class _TransferScreenState extends ConsumerState<TransferScreen> with DebouncedFeeQuote {
  final _phone = TextEditingController();
  final _amount = TextEditingController();
  final _note = TextEditingController();
  late final TransferSubmitter _submitter = TransferSubmitter(ref.read(paymentRepositoryProvider));

  @override
  void initState() {
    super.initState();
    _apply(widget.prefill);
  }

  @override
  void didUpdateWidget(TransferScreen old) {
    super.didUpdateWidget(old);
    // Came back from a QR scan with new data.
    if (widget.prefill != null && !identical(widget.prefill, old.prefill)) {
      _apply(widget.prefill);
    }
  }

  void _apply(TransferPrefill? p) {
    if (p == null) return;
    _phone.text = p.receiverPhone;
    _amount.text = p.amount?.groupedInteger() ?? '';
    amountChanged(_money, immediate: true);
    _note.text = p.note ?? '';
  }

  @override
  void dispose() {
    _phone.dispose();
    _amount.dispose();
    _note.dispose();
    super.dispose();
  }

  String get _receiver => normalizePhone(_phone.text);
  Money? get _money => Money.fromUserInput(_amount.text);

  String? _phoneError(String myPhone) {
    if (_phone.text.isEmpty) return null;
    if (!vnPhone.hasMatch(_phone.text.replaceAll(' ', ''))) return 'Số điện thoại không hợp lệ';
    if (_receiver == myPhone) return 'Không thể chuyển cho chính mình';
    return null;
  }

  /// [fee] null = not known yet (still quoting, or the quote failed): checked on the amount only.
  String? _amountError(Money? balance, Money? fee) {
    final m = _money;
    if (_amount.text.isEmpty) return null;
    if (m == null || !m.isPositive) return 'Số tiền không hợp lệ';
    if (balance != null && m > balance) return 'Vượt quá số dư (${balance.format()})';
    if (balance != null && fee != null && m + fee > balance) {
      return 'Không đủ số dư cho cả phí: cần ${(m + fee).format()}';
    }
    return null;
  }

  Future<void> _continue(Money? fee) async {
    final result = await showModalBottomSheet<TransferResult>(
      context: context,
      useRootNavigator: true, // above the shell's bottom navigation bar
      isScrollControlled: true,
      useSafeArea: true,
      builder: (_) => TransferConfirmSheet(
        submitter: _submitter,
        receiverPhone: _receiver,
        amount: _money!,
        fee: fee,
        note: _note.text.trim().isEmpty ? null : _note.text.trim(),
      ),
    );
    if (!mounted) return;
    ref.invalidate(feeQuoteProvider); // the sheet may have learnt a new fee (FEE_CHANGED)
    if (result == null) return;
    refreshWallet(ref);
    _phone.clear();
    _amount.clear();
    _note.clear();
    setState(() {});
    context.push('/transfer/success', extra: result);
  }

  @override
  Widget build(BuildContext context) {
    final auth = ref.watch(authControllerProvider);
    final myPhone = auth is SignedIn ? auth.phone : '';
    final balance = ref.watch(walletProvider).value?.balance;
    final phoneError = _phoneError(myPhone);
    final quote = feeQuote('TRANSFER', _money);
    final fee = quote?.value?.fee;
    final amountError = _amountError(balance, fee);
    // Wait for the fee: the user confirms knowing what it costs.
    final valid =
        _phone.text.isNotEmpty &&
        phoneError == null &&
        (_money?.isPositive ?? false) &&
        amountError == null &&
        !(quote?.isLoading ?? true);

    return Scaffold(
      appBar: AppBar(
        title: const Text('Chuyển tiền'),
        actions: [
          IconButton(
            tooltip: 'Lịch chuyển tiền',
            icon: const Icon(Icons.event_repeat_rounded),
            onPressed: () => context.push('/schedules'),
          ),
        ],
      ),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
          children: [
            Card(
              child: Padding(
                padding: const EdgeInsets.all(18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    const SectionTitle('Người nhận'),
                    const SizedBox(height: 12),
                    TextField(
                      controller: _phone,
                      keyboardType: TextInputType.phone,
                      onChanged: (_) => setState(() {}),
                      decoration: InputDecoration(
                        labelText: 'Số điện thoại',
                        prefixIcon: const Icon(Icons.person_search_rounded),
                        errorText: phoneError,
                        suffixIcon: IconButton(
                          tooltip: 'Quét mã QR',
                          icon: const Icon(Icons.qr_code_scanner_rounded),
                          onPressed: () => context.push('/scan'),
                        ),
                      ),
                    ),
                    const SizedBox(height: 22),
                    SectionTitle(
                      'Số tiền',
                      trailing: balance == null
                          ? null
                          : Text('Số dư: ${balance.format()}', style: Theme.of(context).textTheme.bodySmall),
                    ),
                    const SizedBox(height: 12),
                    AmountField(
                      controller: _amount,
                      onChanged: (_) => setState(() => amountChanged(_money)),
                      errorText: amountError,
                    ),
                    if (quote != null) ...[const SizedBox(height: 10), FeeSummary(quote: quote)],
                    const SizedBox(height: 12),
                    QuickAmounts(
                      onSelected: (m) => setState(() {
                        _amount.text = m.groupedInteger();
                        amountChanged(m, immediate: true);
                      }),
                    ),
                    const SizedBox(height: 22),
                    TextField(
                      controller: _note,
                      maxLength: 100,
                      decoration: const InputDecoration(
                        labelText: 'Lời nhắn (không bắt buộc)',
                        prefixIcon: Icon(Icons.edit_note_rounded),
                      ),
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 20),
            PrimaryButton(
              label: 'Tiếp tục',
              icon: Icons.arrow_forward_rounded,
              onPressed: valid ? () => _continue(fee) : null,
            ),
            const SizedBox(height: 14),
            Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                Icon(Icons.verified_user_rounded, size: 16, color: Theme.of(context).colorScheme.primary),
                const SizedBox(width: 6),
                Flexible(
                  child: Text(
                    'Bảo vệ bằng mã PIN · OTP cho giao dịch lớn',
                    textAlign: TextAlign.center,
                    style: Theme.of(context).textTheme.bodySmall,
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
