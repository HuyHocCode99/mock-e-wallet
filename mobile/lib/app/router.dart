import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../domain/models/models.dart';
import '../presentation/screens/auth/login_screen.dart';
import '../presentation/screens/auth/register_screen.dart';
import '../presentation/screens/auth/set_pin_screen.dart';
import '../presentation/screens/auth/splash_screen.dart';
import '../presentation/screens/cash/cash_screen.dart';
import '../presentation/screens/home/home_screen.dart';
import '../presentation/screens/home/home_shell.dart';
import '../presentation/screens/qr/my_qr_screen.dart';
import '../presentation/screens/qr/scan_qr_screen.dart';
import '../presentation/screens/schedule/new_schedule_screen.dart';
import '../presentation/screens/schedule/schedules_screen.dart';
import '../presentation/screens/transfer/transfer_screen.dart';
import '../presentation/screens/transfer/transfer_success_screen.dart';
import '../presentation/state/providers.dart';

/// Declarative routes (like React Router). The redirect is the auth guard:
/// it runs on every navigation and whenever the auth state changes.
final routerProvider = Provider<GoRouter>((ref) {
  final auth = ValueNotifier<AuthState>(ref.read(authControllerProvider));
  ref.listen(authControllerProvider, (_, next) => auth.value = next);
  ref.onDispose(auth.dispose);

  const publicRoutes = {'/login', '/register'};

  return GoRouter(
    initialLocation: '/home',
    refreshListenable: auth,
    redirect: (context, state) {
      final s = auth.value;
      final loc = state.matchedLocation;
      if (s is AuthLoading) return loc == '/splash' ? null : '/splash';
      if (s is SignedOut) return publicRoutes.contains(loc) ? null : '/login';
      if (s is SignedIn && s.needsPin && loc != '/pin') return '/pin';
      if (publicRoutes.contains(loc) || loc == '/splash') return '/home';
      return null;
    },
    routes: [
      GoRoute(path: '/splash', builder: (_, _) => const SplashScreen()),
      GoRoute(path: '/login', builder: (_, _) => const LoginScreen()),
      GoRoute(path: '/register', builder: (_, _) => const RegisterScreen()),
      GoRoute(
        path: '/pin',
        builder: (_, state) => SetPinScreen(change: state.uri.queryParameters['mode'] == 'change'),
      ),
      GoRoute(path: '/scan', builder: (_, _) => const ScanQrScreen()),
      GoRoute(path: '/schedules', builder: (_, _) => const SchedulesScreen()),
      GoRoute(path: '/schedules/new', builder: (_, _) => const NewScheduleScreen()),
      GoRoute(
        path: '/transfer/success',
        builder: (_, state) => TransferSuccessScreen(result: state.extra! as TransferResult),
      ),
      // Bottom navigation: each tab keeps its own navigation stack and state.
      StatefulShellRoute.indexedStack(
        builder: (_, _, shell) => HomeShell(shell: shell),
        branches: [
          StatefulShellBranch(
            routes: [GoRoute(path: '/home', builder: (_, _) => const HomeScreen())],
          ),
          StatefulShellBranch(
            routes: [
              GoRoute(
                path: '/transfer',
                builder: (_, state) => TransferScreen(prefill: state.extra as TransferPrefill?),
              ),
            ],
          ),
          StatefulShellBranch(
            routes: [GoRoute(path: '/qr', builder: (_, _) => const MyQrScreen())],
          ),
          StatefulShellBranch(
            routes: [
              GoRoute(
                path: '/cash',
                builder: (_, state) => CashScreen(initialMode: state.uri.queryParameters['mode']),
              ),
            ],
          ),
        ],
      ),
    ],
  );
});
