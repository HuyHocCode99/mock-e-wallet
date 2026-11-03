import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/app/app.dart';
import 'package:mock_wallet/data/storage/token_storage.dart';
import 'package:mock_wallet/presentation/state/providers.dart';

import 'support/fakes.dart';

/// Whole-app tests: real router + providers, fake storage and repositories (no network).
void main() {
  Future<TokenStorage> pumpApp(
    WidgetTester tester, {
    StoredSession? session,
    FakeWallet? wallet,
    FakeAuth? auth,
  }) async {
    final storage = InMemoryTokenStorage();
    if (session != null) await storage.save(session);
    await tester.pumpWidget(
      ProviderScope(
        retry: (_, _) => null,
        overrides: [
          tokenStorageProvider.overrideWithValue(storage),
          if (wallet != null) walletRepositoryProvider.overrideWithValue(wallet),
          if (auth != null) authRepositoryProvider.overrideWithValue(auth),
        ],
        child: const MockWalletApp(),
      ),
    );
    await tester.pumpAndSettle();
    return storage;
  }

  testWidgets('no stored session -> login screen', (tester) async {
    await pumpApp(tester);
    expect(find.text('Chào mừng trở lại'), findsOneWidget);
  });

  testWidgets('expired stored token -> login screen, token wiped', (tester) async {
    final storage = await pumpApp(
      tester,
      session: StoredSession(
        token: fakeJwt(validFor: const Duration(minutes: -5)),
        phone: '0912345678',
      ),
    );
    expect(find.text('Chào mừng trở lại'), findsOneWidget);
    expect(await storage.read(), isNull);
  });

  testWidgets('valid session -> home with balance; scrolling loads the next cursor page', (tester) async {
    final wallet = FakeWallet();
    await pumpApp(
      tester,
      session: StoredSession(token: fakeJwt(), phone: '0912345678'),
      wallet: wallet,
    );

    expect(find.text('1.250.000 ₫'), findsOneWidget);
    expect(find.text('0912 345 678'), findsOneWidget);
    expect(wallet.cursors, [null]);

    await tester.drag(find.byType(CustomScrollView), const Offset(0, -4000));
    await tester.pumpAndSettle();
    expect(wallet.cursors, [null, 'c1']);

    await tester.drag(find.byType(CustomScrollView), const Offset(0, -4000));
    await tester.pumpAndSettle();
    expect(find.text('Bạn đã xem hết lịch sử'), findsOneWidget);
    expect(wallet.cursors, [null, 'c1'], reason: 'no request after hasMore=false');
  });

  testWidgets('after registering: forced to create a PIN, then lands on home', (tester) async {
    tester.view.physicalSize = const Size(1200, 2580); // 400x860 phone
    tester.view.devicePixelRatio = 3;
    addTearDown(tester.view.reset);
    final auth = FakeAuth();
    await pumpApp(tester, wallet: FakeWallet(), auth: auth);
    final container = ProviderScope.containerOf(tester.element(find.byType(MockWalletApp)));

    await container
        .read(authControllerProvider.notifier)
        .register(phone: '0912345678', password: 'abc12345', fullName: 'A');
    await tester.pumpAndSettle();
    expect(find.text('Tạo mã PIN giao dịch'), findsOneWidget);

    Future<void> typePin(String pin) async {
      for (final d in pin.split('')) {
        await tester.tap(find.text(d));
        await tester.pump();
      }
      await tester.pumpAndSettle();
    }

    await typePin('135790');
    expect(find.text('Nhập lại mã PIN'), findsOneWidget);
    await typePin('135790');

    expect(auth.pinsSet, ['135790']);
    expect(find.text('1.250.000 ₫'), findsOneWidget, reason: 'must leave /pin for /home');
  });
}
