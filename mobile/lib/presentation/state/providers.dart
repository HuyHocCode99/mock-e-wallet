import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../app/config.dart';
import '../../core/jwt.dart';
import '../../core/money.dart';
import '../../data/api/api_client.dart';
import '../../data/api/api_error.dart';
import '../../data/repositories/repositories.dart';
import '../../data/storage/token_storage.dart';
import '../../domain/models/models.dart';

// ---------------------------------------------------------------- infrastructure

final tokenStorageProvider = Provider<TokenStorage>((ref) => SecureTokenStorage());

final apiClientProvider = Provider<ApiClient>(
  (ref) => ApiClient(
    baseUrl: AppConfig.apiBaseUrl,
    storage: ref.watch(tokenStorageProvider),
    // 401 anywhere: the session is over, go back to login.
    onUnauthorized: () => ref.read(authControllerProvider.notifier).sessionExpired(),
  ),
);

final authRepositoryProvider = Provider((ref) => AuthRepository(ref.watch(apiClientProvider)));
final walletRepositoryProvider = Provider((ref) => WalletRepository(ref.watch(apiClientProvider)));
final paymentRepositoryProvider = Provider((ref) => PaymentRepository(ref.watch(apiClientProvider)));
final scheduleRepositoryProvider = Provider((ref) => ScheduleRepository(ref.watch(apiClientProvider)));

// ---------------------------------------------------------------- auth

sealed class AuthState {
  const AuthState();
}

/// Still reading secure storage at startup.
class AuthLoading extends AuthState {
  const AuthLoading();
}

class SignedOut extends AuthState {
  const SignedOut({this.sessionExpired = false});
  final bool sessionExpired;
}

class SignedIn extends AuthState {
  const SignedIn({required this.userId, required this.phone, this.needsPin = false, this.pinSkipped = false});
  final String userId;
  final String phone;

  /// Just registered: the router sends the user to "set PIN" before anything else.
  final bool needsPin;

  /// Chose "Để sau" on that step. Only known for this run: the API does not say whether a PIN
  /// exists, so after a restart the menu offers "Đổi mã PIN" and a payment answers PIN_NOT_SET.
  final bool pinSkipped;

  /// The app knows there is no PIN yet: the menu offers "Tạo mã PIN" instead of "Đổi mã PIN".
  bool get pinMissing => needsPin || pinSkipped;
}

class AuthController extends Notifier<AuthState> {
  @override
  AuthState build() {
    _restore();
    return const AuthLoading();
  }

  TokenStorage get _storage => ref.read(tokenStorageProvider);
  AuthRepository get _repo => ref.read(authRepositoryProvider);

  /// App start: a valid access token signs in at once; an expired one is renewed with the refresh
  /// token first. Offline with an expired token: stay signed in, the next call refreshes again.
  Future<void> _restore() async {
    var session = await _storage.read();
    var claims = session == null ? null : JwtClaims.decode(session.token);
    if (session != null && claims != null && claims.isExpired && session.canRefresh) {
      final result = await _repo.refreshSession();
      if (result == RefreshResult.ok) {
        session = await _storage.read();
        claims = session == null ? null : JwtClaims.decode(session.token);
      } else if (result == RefreshResult.network) {
        state = SignedIn(userId: claims.subject, phone: session.phone);
        return;
      } else {
        state = const SignedOut(sessionExpired: true);
        return;
      }
    }
    if (session == null || claims == null || claims.isExpired) {
      await _storage.clear();
      state = const SignedOut();
      return;
    }
    state = SignedIn(userId: claims.subject, phone: session.phone);
  }

  /// Throws ApiError (e.g. INVALID_CREDENTIALS, TOO_MANY_ATTEMPTS); the screen shows it.
  Future<void> login(String phone, String password, {bool needsPin = false}) async {
    final session = await _repo.login(phone: phone, password: password);
    final claims = JwtClaims.decode(session.token);
    if (claims == null) throw StateError('Malformed token from server');
    await _storage.save(session);
    state = SignedIn(userId: claims.subject, phone: phone, needsPin: needsPin);
  }

  Future<void> register({
    required String phone,
    required String password,
    required String fullName,
    String? email,
  }) async {
    await _repo.register(phone: phone, password: password, fullName: fullName, email: email);
    await login(phone, password, needsPin: true);
  }

  void pinConfigured() {
    final s = state;
    if (s is SignedIn) state = SignedIn(userId: s.userId, phone: s.phone);
  }

  /// "Để sau" on the first-time PIN step: stop forcing /pin, remember there is no PIN yet.
  void pinSkipped() {
    final s = state;
    if (s is SignedIn) state = SignedIn(userId: s.userId, phone: s.phone, pinSkipped: true);
  }

  /// Revokes this device's refresh token on the server (best effort: offline still logs out locally).
  Future<void> logout() async {
    final refreshToken = (await _storage.read())?.refreshToken;
    await _storage.clear();
    state = const SignedOut();
    if (refreshToken != null) {
      try {
        await _repo.logout(refreshToken);
      } on ApiError {
        // Offline or server down: the token still expires on its own.
      }
    }
  }

  /// Ends the sessions on every device (e.g. a lost phone), then this one.
  Future<int> logoutEverywhere() async {
    final count = await _repo.logoutAll();
    await _storage.clear();
    state = const SignedOut();
    return count;
  }

  void sessionExpired() {
    if (state is SignedIn) state = const SignedOut(sessionExpired: true);
  }
}

final authControllerProvider = NotifierProvider<AuthController, AuthState>(AuthController.new);

// ---------------------------------------------------------------- wallet & history

/// Rebuilt whenever the signed-in user changes, so no data leaks between accounts.
final walletProvider = FutureProvider<Wallet>((ref) {
  final auth = ref.watch(authControllerProvider);
  if (auth is! SignedIn) throw StateError('Not signed in');
  return ref.watch(walletRepositoryProvider).myWallet();
});

class HistoryState {
  const HistoryState({
    required this.items,
    required this.nextCursor,
    required this.hasMore,
    this.loadingMore = false,
    this.loadMoreError,
  });

  final List<HistoryItem> items;
  final String? nextCursor;
  final bool hasMore;
  final bool loadingMore;
  final Object? loadMoreError;

  HistoryState copyWith({
    List<HistoryItem>? items,
    String? nextCursor,
    bool? hasMore,
    bool? loadingMore,
    Object? loadMoreError,
  }) => HistoryState(
    items: items ?? this.items,
    nextCursor: nextCursor,
    hasMore: hasMore ?? this.hasMore,
    loadingMore: loadingMore ?? this.loadingMore,
    loadMoreError: loadMoreError,
  );
}

/// Infinite scroll over the cursor API: build() loads page 1, loadMore() appends the next page.
class HistoryController extends AsyncNotifier<HistoryState> {
  static const pageSize = 20;

  @override
  Future<HistoryState> build() async {
    final auth = ref.watch(authControllerProvider);
    if (auth is! SignedIn) throw StateError('Not signed in');
    final page = await ref.read(walletRepositoryProvider).history(limit: pageSize);
    return HistoryState(items: page.items, nextCursor: page.nextCursor, hasMore: page.hasMore);
  }

  Future<void> loadMore() async {
    final current = state.value;
    if (current == null || !current.hasMore || current.loadingMore) return; // one request at a time
    state = AsyncData(current.copyWith(loadingMore: true, nextCursor: current.nextCursor));
    try {
      final page = await ref.read(walletRepositoryProvider).history(cursor: current.nextCursor, limit: pageSize);
      if (!ref.mounted) return;
      state = AsyncData(
        HistoryState(items: [...current.items, ...page.items], nextCursor: page.nextCursor, hasMore: page.hasMore),
      );
    } catch (e) {
      if (!ref.mounted) return;
      state = AsyncData(current.copyWith(loadingMore: false, loadMoreError: e, nextCursor: current.nextCursor));
    }
  }
}

final historyProvider = AsyncNotifierProvider<HistoryController, HistoryState>(HistoryController.new);

/// After any money movement: balance and history must be fetched again.
void refreshWallet(WidgetRef ref) {
  ref.invalidate(walletProvider);
  ref.invalidate(historyProvider);
}

// ---------------------------------------------------------------- fees

typedef FeeQuoteKey = ({String type, Money amount});

/// Fee estimate for one amount (read-only on the server). Screens ask only for amounts the user
/// stopped typing for 300 ms (see DebouncedFeeQuote), not for every keystroke.
final feeQuoteProvider = FutureProvider.autoDispose.family<FeeQuote, FeeQuoteKey>((ref, key) {
  final auth = ref.watch(authControllerProvider);
  if (auth is! SignedIn) throw StateError('Not signed in');
  return ref.watch(paymentRepositoryProvider).quoteFee(type: key.type, amount: key.amount);
});

// ---------------------------------------------------------------- scheduled transfers

/// The user's schedules, newest first. Invalidated after create / pause / resume / cancel.
final schedulesProvider = FutureProvider.autoDispose<List<ScheduledTransfer>>((ref) {
  final auth = ref.watch(authControllerProvider);
  if (auth is! SignedIn) throw StateError('Not signed in');
  return ref.watch(scheduleRepositoryProvider).list();
});
