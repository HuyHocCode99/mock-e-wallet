import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/format.dart';
import '../../../data/api/api_error.dart';
import '../../state/providers.dart';
import '../../widgets/balance_card.dart';
import '../../widgets/common.dart';
import '../../widgets/transaction_tile.dart';

class HomeScreen extends ConsumerStatefulWidget {
  const HomeScreen({super.key});

  @override
  ConsumerState<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends ConsumerState<HomeScreen> {
  final _scroll = ScrollController();

  @override
  void initState() {
    super.initState();
    // Infinite scroll: ask for the next cursor page when the user nears the bottom.
    _scroll.addListener(() {
      if (_scroll.position.pixels > _scroll.position.maxScrollExtent - 320) {
        ref.read(historyProvider.notifier).loadMore();
      }
    });
  }

  @override
  void dispose() {
    _scroll.dispose();
    super.dispose();
  }

  String _message(Object e) => e is ApiError ? e.message : 'Có lỗi xảy ra';

  Future<void> _refresh() async {
    refreshWallet(ref);
    await ref.read(historyProvider.future);
  }

  /// For a lost or shared phone: ends the session on every device, this one included.
  Future<void> _logoutEverywhere() async {
    final ok =
        await showDialog<bool>(
          context: context,
          builder: (context) => AlertDialog(
            title: const Text('Đăng xuất mọi thiết bị?'),
            content: const Text(
              'Mọi điện thoại và trình duyệt đang đăng nhập tài khoản này sẽ phải đăng nhập lại '
              '(chậm nhất sau 15 phút).',
            ),
            actions: [
              TextButton(onPressed: () => Navigator.pop(context, false), child: const Text('Giữ lại')),
              FilledButton(onPressed: () => Navigator.pop(context, true), child: const Text('Đăng xuất hết')),
            ],
          ),
        ) ??
        false;
    if (!ok) return;
    try {
      await ref.read(authControllerProvider.notifier).logoutEverywhere();
    } on ApiError catch (e) {
      if (mounted) showAppSnack(context, e.message, error: true);
    }
  }

  @override
  Widget build(BuildContext context) {
    final auth = ref.watch(authControllerProvider);
    final wallet = ref.watch(walletProvider);
    final history = ref.watch(historyProvider);
    final text = Theme.of(context).textTheme;
    final phone = auth is SignedIn ? auth.phone : '';
    final pinMissing = auth is SignedIn && auth.pinMissing;

    return Scaffold(
      body: SafeArea(
        child: RefreshIndicator(
          onRefresh: _refresh,
          child: CustomScrollView(
            controller: _scroll,
            physics: const AlwaysScrollableScrollPhysics(),
            slivers: [
              SliverPadding(
                padding: const EdgeInsets.fromLTRB(20, 16, 12, 8),
                sliver: SliverToBoxAdapter(
                  child: Row(
                    children: [
                      CircleAvatar(
                        radius: 22,
                        backgroundColor: Theme.of(context).colorScheme.primaryContainer,
                        child: Icon(Icons.person_rounded, color: Theme.of(context).colorScheme.primary),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            // The API sends no display name (login returns tokens only), so greet by time
                            // of day and show the account's phone underneath.
                            Text(_greeting(DateTime.now()), style: text.titleMedium),
                            Text(
                              formatPhone(phone),
                              style: text.bodyMedium?.copyWith(color: Theme.of(context).colorScheme.onSurfaceVariant),
                            ),
                          ],
                        ),
                      ),
                      PopupMenuButton<String>(
                        tooltip: 'Tài khoản',
                        icon: const Icon(Icons.more_vert_rounded),
                        onSelected: (v) {
                          if (v == 'schedules') context.push('/schedules');
                          if (v == 'pin') context.push(pinMissing ? '/pin' : '/pin?mode=change');
                          if (v == 'logout') ref.read(authControllerProvider.notifier).logout();
                          if (v == 'logoutAll') _logoutEverywhere();
                        },
                        itemBuilder: (_) => [
                          const PopupMenuItem(
                            value: 'schedules',
                            child: ListTile(leading: Icon(Icons.event_repeat_rounded), title: Text('Lịch chuyển tiền')),
                          ),
                          PopupMenuItem(
                            value: 'pin',
                            child: ListTile(
                              leading: const Icon(Icons.password_rounded),
                              title: Text(pinMissing ? 'Tạo mã PIN' : 'Đổi mã PIN'),
                            ),
                          ),
                          const PopupMenuItem(
                            value: 'logout',
                            child: ListTile(leading: Icon(Icons.logout_rounded), title: Text('Đăng xuất')),
                          ),
                          const PopupMenuItem(
                            value: 'logoutAll',
                            child: ListTile(
                              leading: Icon(Icons.devices_other_rounded),
                              title: Text('Đăng xuất mọi thiết bị'),
                            ),
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
              ),
              SliverPadding(
                padding: const EdgeInsets.fromLTRB(16, 8, 16, 8),
                sliver: SliverToBoxAdapter(
                  child: BalanceCard(
                    balance: wallet.value?.balance,
                    status: wallet.value?.status,
                    loading: wallet.isLoading,
                    actions: [
                      QuickAction(Icons.send_rounded, 'Chuyển', () => context.go('/transfer')),
                      QuickAction(Icons.qr_code_scanner_rounded, 'Quét QR', () => context.push('/scan')),
                      QuickAction(Icons.add_card_rounded, 'Nạp tiền', () => context.go('/cash?mode=in')),
                      QuickAction(Icons.account_balance_rounded, 'Rút tiền', () => context.go('/cash?mode=out')),
                    ],
                  ),
                ),
              ),
              if (wallet.hasError)
                SliverPadding(
                  padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
                  sliver: SliverToBoxAdapter(
                    child: ErrorBanner(message: _message(wallet.error!), onRetry: () => ref.invalidate(walletProvider)),
                  ),
                ),
              const SliverPadding(
                padding: EdgeInsets.fromLTRB(20, 20, 20, 4),
                sliver: SliverToBoxAdapter(child: SectionTitle('Lịch sử giao dịch')),
              ),
              ...history.when(
                loading: () => [SliverList.builder(itemCount: 6, itemBuilder: (_, _) => const _SkeletonTile())],
                error: (e, _) => [
                  SliverPadding(
                    padding: const EdgeInsets.all(16),
                    sliver: SliverToBoxAdapter(
                      child: ErrorBanner(message: _message(e), onRetry: () => ref.invalidate(historyProvider)),
                    ),
                  ),
                ],
                data: (h) => [
                  if (h.items.isEmpty)
                    const SliverToBoxAdapter(child: _EmptyHistory())
                  else
                    SliverPadding(
                      padding: const EdgeInsets.symmetric(horizontal: 20),
                      sliver: SliverList.separated(
                        itemCount: h.items.length,
                        itemBuilder: (_, i) => TransactionTile(item: h.items[i]),
                        separatorBuilder: (_, _) => Divider(
                          height: 1,
                          color: Theme.of(context).colorScheme.outlineVariant.withValues(alpha: 0.4),
                        ),
                      ),
                    ),
                  SliverToBoxAdapter(
                    child: Padding(
                      padding: const EdgeInsets.fromLTRB(16, 12, 16, 32),
                      child: Center(
                        child: h.loadingMore
                            ? const SizedBox(width: 24, height: 24, child: CircularProgressIndicator(strokeWidth: 2.4))
                            : h.loadMoreError != null
                            ? ErrorBanner(
                                message: _message(h.loadMoreError!),
                                onRetry: () => ref.read(historyProvider.notifier).loadMore(),
                              )
                            : h.hasMore
                            ? TextButton(
                                onPressed: () => ref.read(historyProvider.notifier).loadMore(),
                                child: const Text('Tải thêm'),
                              )
                            : h.items.isEmpty
                            ? const SizedBox.shrink()
                            : Text('Bạn đã xem hết lịch sử', style: text.bodySmall),
                      ),
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }
}

String _greeting(DateTime now) => switch (now.hour) {
  < 4 => 'Chào buổi tối', // after midnight is still "evening", not "morning"
  < 11 => 'Chào buổi sáng',
  < 14 => 'Chào buổi trưa',
  < 18 => 'Chào buổi chiều',
  _ => 'Chào buổi tối',
};

class _SkeletonTile extends StatelessWidget {
  const _SkeletonTile();

  @override
  Widget build(BuildContext context) {
    final c = Theme.of(context).colorScheme.surfaceContainerHighest;
    Widget bar(double w, double h) => Container(
      width: w,
      height: h,
      decoration: BoxDecoration(color: c, borderRadius: BorderRadius.circular(8)),
    );
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 20, vertical: 10),
      child: Row(
        children: [
          bar(46, 46),
          const SizedBox(width: 14),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [bar(160, 14), const SizedBox(height: 8), bar(110, 10)],
            ),
          ),
          bar(80, 14),
        ],
      ),
    );
  }
}

class _EmptyHistory extends StatelessWidget {
  const _EmptyHistory();

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.all(40),
      child: Column(
        children: [
          Icon(Icons.receipt_long_rounded, size: 64, color: scheme.outline),
          const SizedBox(height: 12),
          Text('Chưa có giao dịch nào', style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 4),
          Text('Nạp tiền hoặc nhận chuyển khoản để bắt đầu', style: TextStyle(color: scheme.onSurfaceVariant)),
        ],
      ),
    );
  }
}
