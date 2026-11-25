import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:qr_flutter/qr_flutter.dart';

import '../../../app/theme.dart';
import '../../../core/format.dart';
import '../../../core/money.dart';
import '../../../data/api/api_error.dart';
import '../../../domain/models/models.dart';
import '../../state/providers.dart';
import '../../widgets/common.dart';

typedef QrRequest = ({Money? amount, String? note});

/// The payload is signed by the server (HMAC), so it is fetched, never built on the phone.
/// A record is a valid family key: records compare by value.
final myQrProvider = FutureProvider.autoDispose.family<QrPayload, QrRequest>((ref, req) {
  final auth = ref.watch(authControllerProvider);
  if (auth is! SignedIn) throw StateError('Not signed in');
  return ref.watch(walletRepositoryProvider).myQr(amount: req.amount, note: req.note);
});

class MyQrScreen extends ConsumerStatefulWidget {
  const MyQrScreen({super.key});

  @override
  ConsumerState<MyQrScreen> createState() => _MyQrScreenState();
}

class _MyQrScreenState extends ConsumerState<MyQrScreen> {
  QrRequest _req = (amount: null, note: null);

  Future<void> _editAmount() async {
    final result = await showModalBottomSheet<QrRequest>(
      context: context,
      useRootNavigator: true, // above the shell's bottom navigation bar
      isScrollControlled: true,
      useSafeArea: true,
      builder: (_) => _AmountSheet(initial: _req),
    );
    if (result != null) setState(() => _req = result);
  }

  @override
  Widget build(BuildContext context) {
    final qr = ref.watch(myQrProvider(_req));
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;

    return Scaffold(
      appBar: AppBar(title: const Text('QR nhận tiền')),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.fromLTRB(20, 4, 20, 24),
          children: [
            Center(
              child: ConstrainedBox(
                constraints: const BoxConstraints(maxWidth: 380),
                child: Container(
                  decoration: BoxDecoration(
                    gradient: AppColors.brandGradient,
                    borderRadius: BorderRadius.circular(32),
                    boxShadow: [
                      BoxShadow(
                        color: AppColors.brand.withValues(alpha: 0.30),
                        blurRadius: 32,
                        offset: const Offset(0, 14),
                      ),
                    ],
                  ),
                  padding: const EdgeInsets.fromLTRB(22, 22, 22, 24),
                  child: Column(
                    children: [
                      Row(
                        children: [
                          Container(
                            padding: const EdgeInsets.all(8),
                            decoration: BoxDecoration(
                              color: Colors.white.withValues(alpha: 0.18),
                              borderRadius: BorderRadius.circular(12),
                            ),
                            child: const Icon(Icons.account_balance_wallet_rounded, color: Colors.white, size: 20),
                          ),
                          const SizedBox(width: 10),
                          const Text(
                            'Mock Wallet',
                            style: TextStyle(color: Colors.white, fontWeight: FontWeight.w700, fontSize: 16),
                          ),
                          const Spacer(),
                          const Icon(Icons.verified_rounded, color: Colors.white70, size: 18),
                          const SizedBox(width: 4),
                          const Text('Đã ký số', style: TextStyle(color: Colors.white70, fontSize: 12)),
                        ],
                      ),
                      const SizedBox(height: 20),
                      AspectRatio(
                        aspectRatio: 1,
                        child: Container(
                          padding: const EdgeInsets.all(14),
                          decoration: BoxDecoration(color: Colors.white, borderRadius: BorderRadius.circular(24)),
                          child: qr.when(
                            loading: () => const Center(child: CircularProgressIndicator()),
                            error: (e, _) => Center(
                              child: Column(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                                  const Icon(Icons.qr_code_2_rounded, size: 56, color: Colors.black26),
                                  const SizedBox(height: 8),
                                  Text(
                                    e is ApiError ? e.message : 'Không tạo được mã QR',
                                    textAlign: TextAlign.center,
                                    style: const TextStyle(color: Colors.black87),
                                  ),
                                  TextButton(
                                    onPressed: () => ref.invalidate(myQrProvider(_req)),
                                    child: const Text('Thử lại'),
                                  ),
                                ],
                              ),
                            ),
                            // Always black on white, also in dark mode: scanners need the contrast.
                            data: (p) => QrImageView(
                              data: p.payload,
                              padding: EdgeInsets.zero,
                              backgroundColor: Colors.white,
                              eyeStyle: const QrEyeStyle(eyeShape: QrEyeShape.circle, color: AppColors.brandDeep),
                              dataModuleStyle: const QrDataModuleStyle(
                                dataModuleShape: QrDataModuleShape.circle,
                                color: Color(0xFF111827),
                              ),
                              semanticsLabel: 'Mã QR nhận tiền',
                            ),
                          ),
                        ),
                      ),
                      const SizedBox(height: 18),
                      Text(
                        formatPhone(qr.value?.receiverPhone ?? ''),
                        style: const TextStyle(
                          color: Colors.white,
                          fontSize: 20,
                          fontWeight: FontWeight.w700,
                          letterSpacing: 0.5,
                        ),
                      ),
                      const SizedBox(height: 6),
                      AnimatedSwitcher(
                        duration: const Duration(milliseconds: 250),
                        child: _req.amount == null
                            ? const Text(
                                'Quét mã để chuyển tiền cho tôi',
                                key: ValueKey('none'),
                                style: TextStyle(color: Colors.white70),
                              )
                            : Container(
                                key: ValueKey(_req.amount),
                                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 6),
                                decoration: BoxDecoration(
                                  color: Colors.white.withValues(alpha: 0.2),
                                  borderRadius: BorderRadius.circular(99),
                                ),
                                child: Text(
                                  _req.note == null ? _req.amount!.format() : '${_req.amount!.format()} · ${_req.note}',
                                  style: const TextStyle(color: Colors.white, fontWeight: FontWeight.w600),
                                ),
                              ),
                      ),
                      // A QR with an amount is for one payment: the server signs an expiry into it.
                      if (qr.value?.expiresAt != null) ...[
                        const SizedBox(height: 6),
                        Text(
                          'Có hiệu lực đến ${formatDateTime(qr.value!.expiresAt!)}',
                          style: const TextStyle(color: Colors.white70, fontSize: 12),
                        ),
                      ],
                    ],
                  ),
                ),
              ),
            ),
            const SizedBox(height: 24),
            Row(
              children: [
                Expanded(
                  child: OutlinedButton.icon(
                    onPressed: _editAmount,
                    icon: Icon(_req.amount == null ? Icons.add_rounded : Icons.edit_rounded),
                    label: Text(_req.amount == null ? 'Thêm số tiền' : 'Sửa số tiền'),
                  ),
                ),
                const SizedBox(width: 12),
                Expanded(
                  child: FilledButton.tonalIcon(
                    onPressed: qr.value == null
                        ? null
                        : () {
                            Clipboard.setData(ClipboardData(text: qr.value!.payload));
                            showAppSnack(context, 'Đã sao chép mã QR');
                          },
                    icon: const Icon(Icons.copy_rounded),
                    label: const Text('Sao chép'),
                  ),
                ),
              ],
            ),
            if (_req.amount != null) ...[
              const SizedBox(height: 8),
              Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  TextButton(
                    onPressed: () => setState(() => _req = (amount: null, note: null)),
                    child: const Text('Bỏ số tiền'),
                  ),
                  TextButton(
                    onPressed: () => ref.invalidate(myQrProvider(_req)), // new expiry
                    child: const Text('Làm mới mã'),
                  ),
                ],
              ),
            ],
            const SizedBox(height: 18),
            Container(
              padding: const EdgeInsets.all(14),
              decoration: BoxDecoration(
                color: scheme.primaryContainer.withValues(alpha: 0.45),
                borderRadius: BorderRadius.circular(16),
              ),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Icon(Icons.info_outline_rounded, color: scheme.primary, size: 20),
                  const SizedBox(width: 10),
                  Expanded(
                    child: Text(
                      'Mã được máy chủ ký số: người quét không sửa được số điện thoại hay số tiền. '
                      'Người chuyển vẫn phải xác nhận bằng mã PIN của họ.',
                      style: theme.textTheme.bodySmall?.copyWith(height: 1.45),
                    ),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _AmountSheet extends StatefulWidget {
  const _AmountSheet({required this.initial});
  final QrRequest initial;

  @override
  State<_AmountSheet> createState() => _AmountSheetState();
}

class _AmountSheetState extends State<_AmountSheet> {
  late final _amount = TextEditingController(text: widget.initial.amount?.groupedInteger() ?? '');
  late final _note = TextEditingController(text: widget.initial.note ?? '');

  @override
  void dispose() {
    _amount.dispose();
    _note.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final money = Money.fromUserInput(_amount.text);
    final valid = money != null && money.isPositive;
    return Padding(
      padding: EdgeInsets.fromLTRB(20, 0, 20, 20 + MediaQuery.viewInsetsOf(context).bottom),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text('Số tiền muốn nhận', style: Theme.of(context).textTheme.titleLarge, textAlign: TextAlign.center),
          const SizedBox(height: 18),
          AmountField(controller: _amount, onChanged: (_) => setState(() {})),
          const SizedBox(height: 12),
          QuickAmounts(onSelected: (m) => setState(() => _amount.text = m.groupedInteger())),
          const SizedBox(height: 16),
          TextField(
            controller: _note,
            maxLength: 50,
            decoration: const InputDecoration(
              labelText: 'Nội dung (không bắt buộc)',
              prefixIcon: Icon(Icons.edit_note_rounded),
            ),
          ),
          const SizedBox(height: 8),
          PrimaryButton(
            label: 'Tạo mã',
            icon: Icons.qr_code_2_rounded,
            onPressed: valid
                ? () =>
                      Navigator.of(context)
                          .pop<QrRequest>((amount: money, note: _note.text.trim().isEmpty ? null : _note.text.trim()))
                : null,
          ),
        ],
      ),
    );
  }
}
