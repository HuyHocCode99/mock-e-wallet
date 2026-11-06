import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/core/money.dart';
import 'package:mock_wallet/data/api/api_error.dart';
import 'package:mock_wallet/domain/models/models.dart';
import 'package:mock_wallet/presentation/widgets/secure_confirm_sheet.dart';

/// The shared PIN/OTP/fee confirmation used by transfers, withdrawals and new schedules.
void main() {
  Future<void> typePin(WidgetTester tester, String pin) async {
    for (final d in pin.split('')) {
      await tester.tap(find.text(d).last);
      await tester.pump();
    }
    await tester.pumpAndSettle();
  }

  Future<List<String?>> open(
    WidgetTester tester, {
    required List<Object> script,
    required List<(String?, Money?)> calls,
    Future<Money> Function()? requote,
    Future<OtpChallenge> Function()? requestOtp,
  }) async {
    final results = <String?>[];
    await tester.pumpWidget(
      MaterialApp(
        home: Builder(
          builder: (context) => Scaffold(
            body: Center(
              child: FilledButton(
                onPressed: () async => results.add(
                  await showModalBottomSheet<String>(
                    context: context,
                    isScrollControlled: true,
                    builder: (_) => SecureConfirmSheet<String>(
                      title: 'Xác nhận',
                      headline: '20.000.000 ₫',
                      initialFee: Money.dong(20000),
                      rows: (fee) => [('Phí', feeLabel(fee))],
                      submit: (pin, otp, expectedFee) async {
                        calls.add((otp, expectedFee));
                        final next = script.removeAt(0);
                        if (next is ApiError) throw next;
                        return next as String;
                      },
                      requote: requote,
                      requestOtp: requestOtp,
                    ),
                  ),
                ),
                child: const Text('open'),
              ),
            ),
          ),
        ),
      ),
    );
    await tester.tap(find.text('open'));
    await tester.pumpAndSettle();
    return results;
  }

  testWidgets('FEE_CHANGED: shows the new fee, asks the PIN again, sends the new expected fee', (tester) async {
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final calls = <(String?, Money?)>[];
    final results = await open(
      tester,
      script: [
        const ApiError(status: 409, code: 'FEE_CHANGED', detail: 'The fee is now 25000.0000'),
        'done',
      ],
      calls: calls,
      requote: () async => Money.dong(25000),
    );
    expect(find.text('20.000 ₫'), findsOneWidget);

    await typePin(tester, '135790');
    expect(find.text('25.000 ₫'), findsOneWidget); // the new fee is on screen before anything is charged
    expect(find.textContaining('Phí giao dịch vừa thay đổi'), findsOneWidget);
    expect(results, isEmpty); // still open

    await typePin(tester, '135790');
    expect(calls.map((c) => c.$2), [Money.dong(20000), Money.dong(25000)]);
    expect(results, ['done']);
  });

  testWidgets('OTP_REQUIRED: asks for an OTP, then sends PIN + OTP', (tester) async {
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
    final calls = <(String?, Money?)>[];
    final results = await open(
      tester,
      script: [
        const ApiError(status: 403, code: 'OTP_REQUIRED', detail: 'otp'),
        'done',
      ],
      calls: calls,
      requestOtp: () async => const OtpChallenge(expiresInSeconds: 300, sentTo: '091****678'),
    );

    await typePin(tester, '135790');
    expect(find.text('Nhập mã OTP'), findsOneWidget);
    expect(find.textContaining('091****678'), findsOneWidget);

    await typePin(tester, '246802');
    expect(calls.map((c) => c.$1), [null, '246802']);
    expect(results, ['done']);
    await tester.pumpWidget(const SizedBox()); // stop the OTP countdown timer
  });
}
