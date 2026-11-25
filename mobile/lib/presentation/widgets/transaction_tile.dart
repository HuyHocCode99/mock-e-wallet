import 'package:flutter/material.dart';

import '../../app/theme.dart';
import '../../core/format.dart';
import '../../domain/models/models.dart';

/// One line of the history: colored icon by type/direction, short title, counterpart/note, time, signed amount.
class TransactionTile extends StatelessWidget {
  const TransactionTile({super.key, required this.item});
  final HistoryItem item;

  /// Icon and a short title: the counterpart goes on the next line, so the title never gets cut.
  (IconData, String) _describe() => switch (item.type) {
    'CASH_IN' => (Icons.account_balance_rounded, 'Nạp tiền'),
    'CASH_OUT' => (Icons.savings_rounded, 'Rút tiền'),
    'REVERSAL' => (Icons.undo_rounded, item.incoming ? 'Được hoàn tiền' : 'Hoàn tiền giao dịch'),
    _ => item.incoming ? (Icons.south_west_rounded, 'Nhận tiền') : (Icons.north_east_rounded, 'Chuyển tiền'),
  };

  /// "Đến 090****123" / "Từ …" / "Ngân hàng liên kết", then the note, if any.
  String _detail() {
    final c = item.counterparty;
    final who = c == null
        ? null
        : c == 'LINKED_BANK'
        ? 'Ngân hàng liên kết'
        : '${item.incoming ? 'Từ' : 'Đến'} $c';
    return [?who, if (item.description != null && item.description!.isNotEmpty) item.description!].join(' · ');
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final (icon, title) = _describe();
    final color = item.incoming ? AppColors.income : AppColors.expense;
    final detail = _detail();
    final muted = theme.colorScheme.onSurfaceVariant;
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
                if (detail.isNotEmpty) ...[
                  const SizedBox(height: 2),
                  Text(detail, style: theme.textTheme.bodySmall, maxLines: 1, overflow: TextOverflow.ellipsis),
                ],
                const SizedBox(height: 2),
                Text(formatDateTime(item.createdAt), style: theme.textTheme.labelSmall?.copyWith(color: muted)),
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
                Text('Số dư ${item.balanceAfter.format()}', style: theme.textTheme.labelSmall?.copyWith(color: muted)),
            ],
          ),
        ],
      ),
    );
  }
}
