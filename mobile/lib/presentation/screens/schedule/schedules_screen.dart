import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../app/theme.dart';
import '../../../core/format.dart';
import '../../../core/schedule_cron.dart';
import '../../../data/api/api_error.dart';
import '../../../domain/models/models.dart';
import '../../state/intent_key.dart';
import '../../state/providers.dart';
import '../../widgets/common.dart';

/// The user's scheduled / recurring transfers: pause, resume, cancel. Creating one: /schedules/new.
class SchedulesScreen extends ConsumerStatefulWidget {
  const SchedulesScreen({super.key});

  @override
  ConsumerState<SchedulesScreen> createState() => _SchedulesScreenState();
}

class _SchedulesScreenState extends ConsumerState<SchedulesScreen> {
  /// One key per (schedule, action) until it succeeds: a retry after a timeout is the same request.
  final _intent = IntentKey();
  String? _busyId;

  Future<void> _change(ScheduledTransfer s, String action) async {
    if (action == 'cancel' && !await _confirmCancel(s)) return;
    setState(() => _busyId = s.id);
    try {
      await ref
          .read(scheduleRepositoryProvider)
          .change(idempotencyKey: _intent.keyFor('${s.id}|$action'), id: s.id, action: action);
      _intent.complete();
      ref.invalidate(schedulesProvider);
    } on ApiError catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(e.message)));
      }
    } finally {
      if (mounted) setState(() => _busyId = null);
    }
  }

  Future<bool> _confirmCancel(ScheduledTransfer s) async =>
      await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          title: const Text('Hủy lịch chuyển tiền?'),
          content: Text(
            'Lệnh ${s.amount.format()} tới ${formatPhone(s.receiverPhone ?? '')} sẽ không chạy nữa. '
            'Không thể khôi phục.',
          ),
          actions: [
            TextButton(onPressed: () => Navigator.pop(context, false), child: const Text('Giữ lại')),
            FilledButton(onPressed: () => Navigator.pop(context, true), child: const Text('Hủy lệnh')),
          ],
        ),
      ) ??
      false;

  @override
  Widget build(BuildContext context) {
    final schedules = ref.watch(schedulesProvider);
    return Scaffold(
      appBar: AppBar(title: const Text('Lịch chuyển tiền')),
      floatingActionButton: FloatingActionButton.extended(
        onPressed: () => context.push('/schedules/new'),
        icon: const Icon(Icons.add_rounded),
        label: const Text('Tạo lịch'),
      ),
      body: SafeArea(
        child: RefreshIndicator(
          onRefresh: () => ref.refresh(schedulesProvider.future),
          child: switch (schedules) {
            AsyncData(:final value) when value.isEmpty => ListView(
              padding: const EdgeInsets.all(24),
              children: const [_Empty()],
            ),
            AsyncData(:final value) => ListView.separated(
              padding: const EdgeInsets.fromLTRB(16, 8, 16, 96),
              itemCount: value.length,
              separatorBuilder: (_, _) => const SizedBox(height: 10),
              itemBuilder: (_, i) => _ScheduleCard(
                schedule: value[i],
                busy: _busyId == value[i].id,
                onAction: (action) => _change(value[i], action),
              ),
            ),
            AsyncError(:final error) => ListView(
              padding: const EdgeInsets.all(16),
              children: [
                ErrorBanner(
                  message: error is ApiError ? error.message : 'Không tải được danh sách.',
                  onRetry: () => ref.invalidate(schedulesProvider),
                ),
              ],
            ),
            _ => const Center(child: CircularProgressIndicator()),
          },
        ),
      ),
    );
  }
}

class _Empty extends StatelessWidget {
  const _Empty();

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Column(
      children: [
        const SizedBox(height: 40),
        Icon(Icons.event_repeat_rounded, size: 64, color: theme.colorScheme.primary),
        const SizedBox(height: 12),
        Text('Chưa có lịch chuyển tiền', style: theme.textTheme.titleMedium),
        const SizedBox(height: 6),
        Text(
          'Hẹn giờ một lần, hoặc chuyển định kỳ (tiền nhà, tiền điện…). Chỉ cần nhập PIN một lần lúc tạo.',
          textAlign: TextAlign.center,
          style: theme.textTheme.bodyMedium?.copyWith(color: theme.colorScheme.onSurfaceVariant),
        ),
      ],
    );
  }
}

class _ScheduleCard extends StatelessWidget {
  const _ScheduleCard({required this.schedule, required this.busy, required this.onAction});

  final ScheduledTransfer schedule;
  final bool busy;
  final ValueChanged<String> onAction;

  static const _statusText = {
    'ACTIVE': 'Đang chạy',
    'PAUSED': 'Tạm dừng',
    'COMPLETED': 'Hoàn tất',
    'CANCELLED': 'Đã hủy',
    'FAILED': 'Thất bại',
  };

  /// last_error is "CODE: detail"; show something a user understands.
  static String _errorText(String error) {
    final code = error.split(':').first.trim();
    return switch (code) {
      'INSUFFICIENT_FUNDS' => 'Lần chạy gần nhất: không đủ số dư',
      'LIMIT_EXCEEDED' => 'Lần chạy gần nhất: vượt hạn mức',
      'WALLET_NOT_ACTIVE' => 'Lần chạy gần nhất: ví bị đóng băng',
      'INVALID_TRANSFER' => 'Lần chạy gần nhất: người nhận không hợp lệ',
      'MISSED' => 'Không chạy vì đã quá giờ hẹn quá lâu (hệ thống gián đoạn)',
      _ => 'Lần chạy gần nhất bị lỗi',
    };
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final s = schedule;
    final statusColor = switch (s.status) {
      'ACTIVE' => AppColors.income,
      'FAILED' => scheme.error,
      'PAUSED' => Colors.orange.shade700,
      _ => scheme.onSurfaceVariant,
    };
    final when = s.isRecurring ? describeCron(s.cron ?? '') : 'Một lần · ${formatDateTime(s.nextRunAt)}';

    return Card(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 14, 8, 12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(child: Text(s.amount.format(), style: theme.textTheme.titleLarge)),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 3),
                  decoration: BoxDecoration(
                    color: statusColor.withValues(alpha: 0.12),
                    borderRadius: BorderRadius.circular(99),
                  ),
                  child: Text(
                    _statusText[s.status] ?? s.status,
                    style: theme.textTheme.labelMedium?.copyWith(color: statusColor),
                  ),
                ),
                if (s.isOpen)
                  busy
                      ? const Padding(
                          padding: EdgeInsets.all(12),
                          child: SizedBox(width: 20, height: 20, child: CircularProgressIndicator(strokeWidth: 2.4)),
                        )
                      : PopupMenuButton<String>(
                          tooltip: 'Thao tác',
                          onSelected: onAction,
                          itemBuilder: (_) => [
                            if (s.status == 'ACTIVE') const PopupMenuItem(value: 'pause', child: Text('Tạm dừng')),
                            if (s.status == 'PAUSED') const PopupMenuItem(value: 'resume', child: Text('Chạy lại')),
                            const PopupMenuItem(value: 'cancel', child: Text('Hủy lệnh')),
                          ],
                        )
                else
                  const SizedBox(width: 12),
              ],
            ),
            const SizedBox(height: 4),
            Text('Tới ${formatPhone(s.receiverPhone ?? '—')}', style: theme.textTheme.bodyMedium),
            Text(when, style: theme.textTheme.bodyMedium?.copyWith(color: scheme.onSurfaceVariant)),
            if (s.description != null && s.description!.isNotEmpty)
              Text('“${s.description}”', style: theme.textTheme.bodySmall),
            const SizedBox(height: 6),
            Wrap(
              spacing: 12,
              children: [
                if (s.status == 'ACTIVE')
                  Text('Lần tới: ${formatDateTime(s.nextRunAt)}', style: theme.textTheme.bodySmall),
                if (s.isRecurring)
                  Text(
                    'Đã chạy ${s.runCount}${s.maxRuns != null ? '/${s.maxRuns}' : ''} lần',
                    style: theme.textTheme.bodySmall,
                  ),
              ],
            ),
            if (s.lastError != null) ...[
              const SizedBox(height: 4),
              Text(_errorText(s.lastError!), style: theme.textTheme.bodySmall?.copyWith(color: scheme.error)),
            ],
          ],
        ),
      ),
    );
  }
}
