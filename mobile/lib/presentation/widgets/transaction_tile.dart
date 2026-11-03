import 'package:flutter/material.dart';

import '../../app/theme.dart';
import '../../core/format.dart';
import '../../domain/models/models.dart';

/// One line of the history: colored icon by type/direction, title, time, signed amount.
class TransactionTile extends StatelessWidget {
  const TransactionTile({super.key, required this.item});
  final HistoryItem item;

  (IconData, String) _describe() {
    final who = item.counterparty == null || item.counterparty == 'LINKED_BANK' ? null : item.counterparty;
    switch (item.type) {
      case 'CASH_IN':
        return (Icons.account_balance_rounded, 'Nạp tiền');
      case 'CASH_OUT':
        return (Icons.savings_rounded, 'Rút tiền');
      case 'REVERSAL':
        return (Icons.undo_rounded, item.incoming ? 'Được hoàn tiền' : 'Hoàn tiền giao dịch');
      default:
        return item.incoming
            ? (Icons.south_west_rounded, 'Nhận${who == null ? ' tiền' : ' từ $who'}')
            : (Icons.north_east_rounded, 'Chuyển${who == null ? ' tiền' : ' đến $who'}');
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final (icon, title) = _describe();
    final color = item.incoming ? AppColors.income : AppColors.expense;
    final subtitle = [
      formatDateTime(item.createdAt),
      if (item.description != null && item.description!.isNotEmpty) item.description!,
    ].join(' · ');
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8),
      child: Row(
        children: [
          Container(
            width: 46,
            height: 46,
            decoration: BoxDecoration(color: color.withValues(alpha: 0.12), borderRadius: BorderRadius.circular(15)),
            child: Icon(icon, color: color),
          ),
          const SizedBox(width: 14),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: theme.textTheme.bodyLarge?.copyWith(fontWeight: FontWeight.w600),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
                const SizedBox(height: 2),
                Text(
                  subtitle,
                  style: theme.textTheme.bodySmall?.copyWith(color: theme.colorScheme.onSurfaceVariant),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ],
            ),
          ),
          const SizedBox(width: 10),
          Column(
            crossAxisAlignment: CrossAxisAlignment.end,
            children: [
              Text(
                '${item.incoming ? '+' : '−'}${item.amount.format()}',
                style: theme.textTheme.bodyLarge?.copyWith(fontWeight: FontWeight.w700, color: color),
              ),
              if (item.status == 'REVERSED')
                Text(
                  'Đã hoàn',
                  style: theme.textTheme.labelSmall?.copyWith(color: AppColors.warning, fontWeight: FontWeight.w600),
                )
              else
                Text(
                  'Số dư ${item.balanceAfter.format()}',
                  style: theme.textTheme.labelSmall?.copyWith(color: theme.colorScheme.onSurfaceVariant),
                ),
            ],
          ),
        ],
      ),
    );
  }
}
