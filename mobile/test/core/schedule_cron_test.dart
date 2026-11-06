import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/core/schedule_cron.dart';

void main() {
  group('buildCron (Spring 6 fields, server zone Asia/Ho_Chi_Minh)', () {
    test('every shape the form offers', () {
      expect(buildCron(Frequency.daily, hour: 8, minute: 0), '0 0 8 * * *');
      expect(buildCron(Frequency.weekdays, hour: 9, minute: 30), '0 30 9 * * MON-FRI');
      expect(buildCron(Frequency.weekly, hour: 7, minute: 5, weekday: 7), '0 5 7 * * SUN');
      expect(buildCron(Frequency.monthly, hour: 7, minute: 30, dayOfMonth: 1), '0 30 7 1 * *');
    });

    test('out of range values are refused, never sent', () {
      expect(() => buildCron(Frequency.daily, hour: 24, minute: 0), throwsRangeError);
      expect(() => buildCron(Frequency.monthly, hour: 8, minute: 0, dayOfMonth: 31), throwsRangeError);
      expect(() => buildCron(Frequency.weekly, hour: 8, minute: 0, weekday: 0), throwsRangeError);
    });
  });

  group('describeCron', () {
    test('round trip of what the app builds', () {
      expect(describeCron(buildCron(Frequency.daily, hour: 8, minute: 0)), '08:00 hằng ngày');
      expect(describeCron(buildCron(Frequency.weekdays, hour: 9, minute: 30)), '09:30 thứ 2 – thứ 6');
      expect(describeCron(buildCron(Frequency.weekly, hour: 7, minute: 5, weekday: 1)), '07:05 Thứ 2 hằng tuần');
      expect(
        describeCron(buildCron(Frequency.monthly, hour: 7, minute: 30, dayOfMonth: 15)),
        '07:30 ngày 15 hằng tháng',
      );
    });

    test('anything else is shown as it is', () {
      expect(describeCron('0 */30 * * * *'), '0 */30 * * * *');
      expect(describeCron('garbage'), 'garbage');
    });
  });
}
