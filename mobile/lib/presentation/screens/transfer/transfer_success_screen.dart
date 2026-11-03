import 'package:flutter/material.dart';
import 'package:go_router/go_router.dart';

import '../../../app/theme.dart';
import '../../../core/format.dart';
import '../../../domain/models/models.dart';

class TransferSuccessScreen extends StatelessWidget {
  const TransferSuccessScreen({super.key, required this.result});
  final TransferResult result;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Scaffold(
      body: SafeArea(
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 440),
            child: Padding(
              padding: const EdgeInsets.all(24),
              child: Column(
                children: [
                  const Spacer(),
                  TweenAnimationBuilder<double>(
                    tween: Tween(begin: 0.4, end: 1),
                    duration: const Duration(milliseconds: 600),
                    curve: Curves.elasticOut,
                    builder: (_, s, child) => Transform.scale(scale: s, child: child),
                    child: Container(
                      width: 104,
                      height: 104,
                      decoration: BoxDecoration(
                        color: AppColors.income,
                        shape: BoxShape.circle,
                        boxShadow: [
                          BoxShadow(
                            color: AppColors.income.withValues(alpha: 0.35),
                            blurRadius: 30,
                            offset: const Offset(0, 12),
                          ),
                        ],
                      ),
                      child: const Icon(Icons.check_rounded, color: Colors.white, size: 60),
                    ),
                  ),
                  const SizedBox(height: 24),
                  Text('Chuyển tiền thành công', style: theme.textTheme.titleLarge),
                  const SizedBox(height: 8),
                  Text(
                    result.amount.format(),
                    style: theme.textTheme.headlineMedium?.copyWith(color: theme.colorScheme.primary),
                  ),
                  const SizedBox(height: 24),
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.all(18),
                      child: Column(
                        children: [
                          _line(context, 'Người nhận', formatPhone(result.receiverPhone)),
                          if (result.description != null) _line(context, 'Lời nhắn', result.description!),
                          _line(context, 'Phí', result.fee.isZero ? 'Miễn phí' : result.fee.format()),
                          if (result.fee.isPositive)
                            _line(context, 'Tổng đã trừ', (result.amount + result.fee).format()),
                          _line(context, 'Thời gian', formatDateTime(result.completedAt)),
                          _line(context, 'Mã giao dịch', result.transactionId.substring(0, 8).toUpperCase()),
                          _line(context, 'Số dư còn lại', result.balanceAfter.format()),
                        ],
                      ),
                    ),
                  ),
                  const Spacer(),
                  FilledButton(onPressed: () => context.go('/home'), child: const Text('Về trang chủ')),
                  const SizedBox(height: 10),
                  OutlinedButton(onPressed: () => context.go('/transfer'), child: const Text('Chuyển tiếp')),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _line(BuildContext context, String label, String value) {
    final theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 5),
      child: Row(
        children: [
          Text(label, style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant)),
          const Spacer(),
          Text(value, style: theme.textTheme.bodyMedium?.copyWith(fontWeight: FontWeight.w600)),
        ],
      ),
    );
  }
}
