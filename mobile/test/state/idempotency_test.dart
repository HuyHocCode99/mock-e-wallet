import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/core/money.dart';
import 'package:mock_wallet/data/api/api_error.dart';
import 'package:mock_wallet/presentation/state/intent_key.dart';
import 'package:mock_wallet/presentation/state/transfer_submitter.dart';

import '../support/fakes.dart';

void main() {
  group('IntentKey', () {
    test('same intent -> same key until completed', () {
      final k = IntentKey();
      final a = k.keyFor('x');
      expect(k.keyFor('x'), a);
      expect(k.current, a);
      k.complete();
      expect(k.current, isNull);
      expect(k.keyFor('x'), isNot(a));
    });

    test('changed intent (other amount) -> new key', () {
      final k = IntentKey();
      expect(k.keyFor('0912|100'), isNot(k.keyFor('0912|200')));
    });
  });

  group('TransferSubmitter', () {
    final amount = Money.dong(250000);

    test('timeout then retry reuses the SAME key (server can replay, never double-spend)', () async {
      final fake = FakePayments([timeout, 'ok']);
      final s = TransferSubmitter(fake);

      await expectLater(s.submit(receiverPhone: '0912345678', amount: amount, pin: '135790'), throwsA(isA<ApiError>()));
      await s.submit(receiverPhone: '0912345678', amount: amount, pin: '135790');

      expect(fake.keys, hasLength(2));
      expect(fake.keys[0], fake.keys[1]);
    });

    test('OTP_REQUIRED then the call with the OTP uses the same key', () async {
      const otpRequired = ApiError(status: 403, code: 'OTP_REQUIRED', detail: 'otp');
      final fake = FakePayments([otpRequired, 'ok']);
      final s = TransferSubmitter(fake);

      await expectLater(s.submit(receiverPhone: '0912345678', amount: amount, pin: '135790'), throwsA(isA<ApiError>()));
      await s.submit(receiverPhone: '0912345678', amount: amount, pin: '135790', otp: '123456');

      expect(fake.keys[0], fake.keys[1]);
      expect(fake.otps, [null, '123456']);
    });

    test('after a success the next transfer gets a NEW key, even with identical data', () async {
      final fake = FakePayments(['ok', 'ok']);
      final s = TransferSubmitter(fake);

      await s.submit(receiverPhone: '0912345678', amount: amount, pin: '135790');
      expect(s.currentKey, isNull);
      await s.submit(receiverPhone: '0912345678', amount: amount, pin: '135790');

      expect(fake.keys[0], isNot(fake.keys[1]));
    });

    test('editing the amount after a timeout starts a new intent', () async {
      final fake = FakePayments([timeout, 'ok']);
      final s = TransferSubmitter(fake);

      await expectLater(s.submit(receiverPhone: '0912345678', amount: amount, pin: '135790'), throwsA(isA<ApiError>()));
      await s.submit(receiverPhone: '0912345678', amount: Money.dong(300000), pin: '135790');

      expect(fake.keys[0], isNot(fake.keys[1]));
    });
  });
}
