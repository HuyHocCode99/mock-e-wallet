import 'dart:async';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../core/money.dart';
import '../../domain/models/models.dart';
import 'providers.dart';

/// Debounced fee quotes for a screen with an amount field: the fee of an amount is fetched only
/// once the user has stopped typing for [_delay]. Until then the quote reads as loading, so the
/// "Continue" button stays disabled and the user never confirms without seeing the fee.
mixin DebouncedFeeQuote<T extends ConsumerStatefulWidget> on ConsumerState<T> {
  static const _delay = Duration(milliseconds: 300);

  Timer? _feeTimer;
  Money? _settledAmount;

  /// Call on every change of the amount. [immediate]: chosen in one go (quick chip, QR prefill).
  void amountChanged(Money? amount, {bool immediate = false}) {
    _feeTimer?.cancel();
    if (immediate) {
      _settledAmount = amount;
      return;
    }
    _feeTimer = Timer(_delay, () {
      if (mounted) setState(() => _settledAmount = amount);
    });
  }

  /// null when there is no valid amount; loading while the user is still typing.
  AsyncValue<FeeQuote>? feeQuote(String type, Money? amount) {
    if (amount == null || !amount.isPositive) return null;
    if (amount != _settledAmount) return const AsyncLoading();
    return ref.watch(feeQuoteProvider((type: type, amount: amount)));
  }

  @override
  void dispose() {
    _feeTimer?.cancel();
    super.dispose();
  }
}
