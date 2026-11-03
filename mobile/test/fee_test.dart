import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/app/app.dart';
import 'package:mock_wallet/core/money.dart';
import 'package:mock_wallet/data/api/api_error.dart';
import 'package:mock_wallet/data/storage/token_storage.dart';
import 'package:mock_wallet/domain/models/models.dart';
import 'package:mock_wallet/presentation/state/providers.dart';

import 'support/fakes.dart';

void main() {
  group('parsing', () {
    test('fee quote and the fee of a booked transfer / cash-out', () {
      final q = FeeQuote.fromJson({'amount': '25000000.0000', 'fee': '25000.0000', 'total': '25025000.0000'});
      expect(q.fee, Money.dong(25000));
      expect(q.isFree, isFalse);

      final t = TransferResult.fromJson({
        'transactionId': 't',
        'amount': '25000000.0000',
        'feeAmount': '25000.0000',
        'receiverPhone': '0912345678',
        'senderBalanceAfter': '1.0000',
        'completedAt': '2026-11-03T10:00:00Z',
      });
      expect(t.fee, Money.dong(25000));

      // A response stored before fees existed (idempotent replay) has no feeAmount.
      final old = CashResult.fromJson({
        'transactionId': 'c',
        'type': 'CASH_OUT',
        'amount': '10.0000',
        'balanceAfter': '0.0000',
      });
      expect(old.fee, Money.zero);
    });

    test('LIMIT_EXCEEDED gets a message per limit kind', () {
      ApiError limit(String detail) => ApiError.fromDio(
        DioException.badResponse(
          statusCode: 422,
          requestOptions: RequestOptions(path: '/x'),
          response: Response(
            requestOptions: RequestOptions(path: '/x'),
            statusCode: 422,
            data: {'code': 'LIMIT_EXCEEDED', 'detail': detail},
          ),
        ),
      );
      expect(
        limit('Amount above the per-transaction TRANSFER limit of 50000000.0000 VND').message,
        contains('một giao dịch'),
      );
      expect(limit('The daily TRANSFER limit of 300 transactions would be exceeded').message, contains('trong ngày'));
      expect(
        limit('The monthly overall limit of 2000000000.0000 VND would be exceeded').message,
        contains('trong tháng'),
      );
    });
  });

  group('transfer screen', () {
    Future<void> openTransfer(WidgetTester tester, {required String balance}) async {
      tester.view.physicalSize = const Size(1200, 2580); // 400x860 phone
      tester.view.devicePixelRatio = 3;
      addTearDown(tester.view.reset);
      final storage = InMemoryTokenStorage();
      await storage.save(StoredSession(token: fakeJwt(), phone: '0912345678'));
      await tester.pumpWidget(
        ProviderScope(
          retry: (_, _) => null,
          overrides: [
            tokenStorageProvider.overrideWithValue(storage),
            walletRepositoryProvider.overrideWithValue(FakeWallet(balance: balance)),
            paymentRepositoryProvider.overrideWithValue(FakePayments([])),
          ],
          child: const MockWalletApp(),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('Chuyển tiền').last); // bottom navigation
      await tester.pumpAndSettle();
      await tester.enterText(find.widgetWithText(TextField, 'Số điện thoại người nhận'), '0987654321');
    }

    Future<void> typeAmount(WidgetTester tester, String digits) async {
      await tester.enterText(find.widgetWithText(TextField, 'Số tiền'), digits);
      await tester.pump(const Duration(milliseconds: 350)); // debounce
      await tester.pumpAndSettle();
    }

    FilledButton continueButton(WidgetTester tester) =>
        tester.widget<FilledButton>(find.widgetWithText(FilledButton, 'Tiếp tục'));

    testWidgets('small transfer is free', (tester) async {
      await openTransfer(tester, balance: '1000000.0000');
      await typeAmount(tester, '300000');

      expect(find.text('Miễn phí giao dịch'), findsOneWidget);
      expect(continueButton(tester).onPressed, isNotNull);
    });

    testWidgets('fee is shown and the balance must cover amount + fee', (tester) async {
      await openTransfer(tester, balance: '10000000.0000');
      await typeAmount(tester, '10000000');

      expect(find.text('Phí 10.000 ₫ · Tổng trừ 10.010.000 ₫'), findsOneWidget);
      expect(find.text('Không đủ số dư cho cả phí: cần 10.010.000 ₫'), findsOneWidget);
      expect(continueButton(tester).onPressed, isNull);

      await typeAmount(tester, '9990000'); // below the fee threshold: free, fits the balance
      expect(find.text('Miễn phí giao dịch'), findsOneWidget);
      expect(continueButton(tester).onPressed, isNotNull);
    });
  });
}
