/// Recurring schedules as the user thinks of them ("every day at 08:00"), turned into the
/// 6-field Spring cron the backend expects ("0 0 8 * * *"), and back into words for display.
/// Plain Dart (no Flutter) so it is unit-tested. The server evaluates cron in Asia/Ho_Chi_Minh.
enum Frequency { daily, weekdays, weekly, monthly }

const weekdayCodes = ['MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT', 'SUN'];
const weekdayNames = ['Thứ 2', 'Thứ 3', 'Thứ 4', 'Thứ 5', 'Thứ 6', 'Thứ 7', 'Chủ nhật'];

/// [weekday] 1 (Monday) .. 7 (Sunday) for weekly; [dayOfMonth] 1..28 for monthly (28 so that it
/// exists in every month).
String buildCron(Frequency f, {required int hour, required int minute, int weekday = 1, int dayOfMonth = 1}) {
  RangeError.checkValueInInterval(hour, 0, 23, 'hour');
  RangeError.checkValueInInterval(minute, 0, 59, 'minute');
  return switch (f) {
    Frequency.daily => '0 $minute $hour * * *',
    Frequency.weekdays => '0 $minute $hour * * MON-FRI',
    Frequency.weekly => '0 $minute $hour * * ${weekdayCodes[RangeError.checkValueInInterval(weekday, 1, 7) - 1]}',
    Frequency.monthly => '0 $minute $hour ${RangeError.checkValueInInterval(dayOfMonth, 1, 28)} * *',
  };
}

String _two(int v) => v.toString().padLeft(2, '0');

/// "0 30 7 1 * *" -> "07:30 ngày 1 hằng tháng". Anything else is shown as it is.
String describeCron(String cron) {
  final p = cron.trim().split(RegExp(r'\s+'));
  if (p.length != 6 || p[0] != '0' || p[4] != '*') return cron;
  final minute = int.tryParse(p[1]);
  final hour = int.tryParse(p[2]);
  if (minute == null || hour == null) return cron;
  final at = '${_two(hour)}:${_two(minute)}';
  final dom = p[3];
  final dow = p[5];
  if (dom == '*' && dow == '*') return '$at hằng ngày';
  if (dom == '*' && dow == 'MON-FRI') return '$at thứ 2 – thứ 6';
  if (dom == '*' && weekdayCodes.contains(dow)) return '$at ${weekdayNames[weekdayCodes.indexOf(dow)]} hằng tuần';
  if (int.tryParse(dom) != null && dow == '*') return '$at ngày $dom hằng tháng';
  return cron;
}
