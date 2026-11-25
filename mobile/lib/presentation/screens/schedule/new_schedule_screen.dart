import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../core/format.dart';
import '../../../core/money.dart';
import '../../../core/schedule_cron.dart';
import '../../../domain/models/models.dart';
import '../../state/intent_key.dart';
import '../../state/providers.dart';
import '../../widgets/common.dart';
import '../../widgets/secure_confirm_sheet.dart';

/// Creates a ONCE or RECURRING transfer. The PIN (and the OTP for a large amount) is asked ONCE
/// here: every later run is a standing authorization executed by the server, which still checks
/// fees, limits and the balance at each run.
class NewScheduleScreen extends ConsumerStatefulWidget {
  const NewScheduleScreen({super.key});

  @override
  ConsumerState<NewScheduleScreen> createState() => _NewScheduleScreenState();
}

class _NewScheduleScreenState extends ConsumerState<NewScheduleScreen> {
  final _phone = TextEditingController();
  final _amount = TextEditingController();
  final _note = TextEditingController();
  final _maxRuns = TextEditingController();
  final _intent = IntentKey(); // same draft => same key (retry, OTP round trip)

  bool _recurring = false;
  DateTime? _date; // ONCE: local date
  TimeOfDay _time = const TimeOfDay(hour: 8, minute: 0);
  Frequency _frequency = Frequency.monthly;
  int _weekday = 1;
  int _dayOfMonth = 1;

  @override
  void dispose() {
    _phone.dispose();
    _amount.dispose();
    _note.dispose();
    _maxRuns.dispose();
    super.dispose();
  }

  String get _receiver => normalizePhone(_phone.text);
  Money? get _money => Money.fromUserInput(_amount.text);

  /// ONCE: local date + time -> UTC, whole seconds (the server compares run times exactly).
  DateTime? get _runAt {
    final d = _date;
    if (d == null) return null;
    return DateTime(d.year, d.month, d.day, _time.hour, _time.minute).toUtc();
  }

  int? get _maxRunsValue => int.tryParse(_maxRuns.text.trim());

  String? _phoneError(String myPhone) {
    if (_phone.text.isEmpty) return null;
    if (!vnPhone.hasMatch(_phone.text.replaceAll(' ', ''))) return 'Số điện thoại không hợp lệ';
    if (_receiver == myPhone) return 'Không thể chuyển cho chính mình';
    return null;
  }

  String? get _whenError {
    if (_recurring) {
      if (_maxRuns.text.trim().isNotEmpty && (_maxRunsValue == null || _maxRunsValue! < 1)) {
        return 'Số lần phải là số nguyên dương';
      }
      return null;
    }
    final at = _runAt;
    if (at == null) return null;
    final now = DateTime.now().toUtc();
    if (at.isBefore(now.add(const Duration(minutes: 2)))) return 'Chọn thời điểm sau ít nhất vài phút nữa';
    if (at.isAfter(now.add(const Duration(days: 366)))) return 'Tối đa 366 ngày tới';
    return null;
  }

  ScheduleDraft _draft() {
    final note = _note.text.trim();
    return ScheduleDraft(
      receiverPhone: _receiver,
      amount: _money!,
      recurring: _recurring,
      runAt: _recurring ? null : _runAt,
      cron: _recurring
          ? buildCron(_frequency, hour: _time.hour, minute: _time.minute, weekday: _weekday, dayOfMonth: _dayOfMonth)
          : null,
      maxRuns: _recurring ? _maxRunsValue : null,
      description: note.isEmpty ? null : note,
    );
  }

  Future<void> _pickDate() async {
    final now = DateTime.now();
    final picked = await showDatePicker(
      context: context,
      initialDate: _date ?? now.add(const Duration(days: 1)),
      firstDate: DateTime(now.year, now.month, now.day),
      lastDate: now.add(const Duration(days: 365)),
    );
    if (picked != null) setState(() => _date = picked);
  }

  Future<void> _pickTime() async {
    final picked = await showTimePicker(context: context, initialTime: _time);
    if (picked != null) setState(() => _time = picked);
  }

  Future<void> _continue() async {
    final draft = _draft();
    final key = _intent.keyFor(draft.fingerprint);
    final schedules = ref.read(scheduleRepositoryProvider);
    final payments = ref.read(paymentRepositoryProvider);
    final when = draft.recurring ? describeCron(draft.cron!) : formatDateTime(draft.runAt!.toIso8601String());

    final created = await showModalBottomSheet<ScheduledTransfer>(
      context: context,
      useRootNavigator: true, // above the shell's bottom navigation bar
      isScrollControlled: true,
      useSafeArea: true,
      builder: (_) => SecureConfirmSheet<ScheduledTransfer>(
        title: draft.recurring ? 'Xác nhận chuyển định kỳ' : 'Xác nhận hẹn giờ chuyển',
        headline: draft.amount.format(),
        rows: (_) => [
          ('Người nhận', formatPhone(draft.receiverPhone)),
          ('Thời gian', when),
          if (draft.maxRuns != null) ('Số lần', '${draft.maxRuns} lần'),
          if (draft.description != null) ('Lời nhắn', draft.description!),
          ('Phí', 'Theo biểu phí lúc chạy'),
        ],
        submit: (pin, otp, _) => schedules.create(idempotencyKey: key, draft: draft, pin: pin, otp: otp),
        // Purpose SCHEDULE: the server refuses a TRANSFER code for a standing order.
        requestOtp: () => payments.requestScheduleOtp(receiverPhone: draft.receiverPhone, amount: draft.amount),
      ),
    );
    if (created == null || !mounted) return;
    _intent.complete();
    ref.invalidate(schedulesProvider);
    ScaffoldMessenger.of(
      context,
    ).showSnackBar(SnackBar(content: Text(draft.recurring ? 'Đã tạo lịch chuyển định kỳ' : 'Đã hẹn giờ chuyển tiền')));
    context.pop();
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final auth = ref.watch(authControllerProvider);
    final myPhone = auth is SignedIn ? auth.phone : '';
    final phoneError = _phoneError(myPhone);
    final money = _money;
    final amountError = _amount.text.isNotEmpty && (money == null || !money.isPositive) ? 'Số tiền không hợp lệ' : null;
    final whenError = _whenError;
    final valid =
        _phone.text.isNotEmpty &&
        phoneError == null &&
        money != null &&
        money.isPositive &&
        whenError == null &&
        (_recurring || _date != null);
    final timeText = '${_time.hour.toString().padLeft(2, '0')}:${_time.minute.toString().padLeft(2, '0')}';

    return Scaffold(
      appBar: AppBar(title: const Text('Tạo lịch chuyển tiền')),
      body: SafeArea(
        child: ListView(
          padding: const EdgeInsets.fromLTRB(16, 4, 16, 24),
          children: [
            Card(
              child: Padding(
                padding: const EdgeInsets.all(18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    const SectionTitle('Người nhận và số tiền'),
                    const SizedBox(height: 12),
                    TextField(
                      controller: _phone,
                      keyboardType: TextInputType.phone,
                      onChanged: (_) => setState(() {}),
                      decoration: InputDecoration(
                        labelText: 'Số điện thoại người nhận',
                        prefixIcon: const Icon(Icons.person_search_rounded),
                        errorText: phoneError,
                      ),
                    ),
                    const SizedBox(height: 14),
                    AmountField(controller: _amount, onChanged: (_) => setState(() {}), errorText: amountError),
                    const SizedBox(height: 14),
                    TextField(
                      controller: _note,
                      maxLength: 100,
                      decoration: const InputDecoration(
                        labelText: 'Lời nhắn (không bắt buộc)',
                        prefixIcon: Icon(Icons.edit_note_rounded),
                      ),
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 12),
            Card(
              child: Padding(
                padding: const EdgeInsets.all(18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    const SectionTitle('Thời gian'),
                    const SizedBox(height: 12),
                    SegmentedButton<bool>(
                      segments: const [
                        ButtonSegment(value: false, icon: Icon(Icons.schedule_rounded), label: Text('Một lần')),
                        ButtonSegment(value: true, icon: Icon(Icons.repeat_rounded), label: Text('Định kỳ')),
                      ],
                      selected: {_recurring},
                      showSelectedIcon: false,
                      onSelectionChanged: (s) => setState(() => _recurring = s.first),
                    ),
                    const SizedBox(height: 14),
                    if (!_recurring)
                      OutlinedButton.icon(
                        onPressed: _pickDate,
                        icon: const Icon(Icons.calendar_month_rounded),
                        label: Text(
                          _date == null
                              ? 'Chọn ngày'
                              : '${_date!.day.toString().padLeft(2, '0')}/${_date!.month.toString().padLeft(2, '0')}/${_date!.year}',
                        ),
                      )
                    else ...[
                      DropdownButtonFormField<Frequency>(
                        initialValue: _frequency,
                        decoration: const InputDecoration(labelText: 'Lặp lại'),
                        items: const [
                          DropdownMenuItem(value: Frequency.daily, child: Text('Hằng ngày')),
                          DropdownMenuItem(value: Frequency.weekdays, child: Text('Thứ 2 – thứ 6')),
                          DropdownMenuItem(value: Frequency.weekly, child: Text('Hằng tuần')),
                          DropdownMenuItem(value: Frequency.monthly, child: Text('Hằng tháng')),
                        ],
                        onChanged: (f) => setState(() => _frequency = f ?? _frequency),
                      ),
                      if (_frequency == Frequency.weekly) ...[
                        const SizedBox(height: 12),
                        DropdownButtonFormField<int>(
                          initialValue: _weekday,
                          decoration: const InputDecoration(labelText: 'Vào'),
                          items: [
                            for (var i = 1; i <= 7; i++) DropdownMenuItem(value: i, child: Text(weekdayNames[i - 1])),
                          ],
                          onChanged: (v) => setState(() => _weekday = v ?? _weekday),
                        ),
                      ],
                      if (_frequency == Frequency.monthly) ...[
                        const SizedBox(height: 12),
                        DropdownButtonFormField<int>(
                          initialValue: _dayOfMonth,
                          decoration: const InputDecoration(labelText: 'Ngày trong tháng (1–28)'),
                          items: [for (var d = 1; d <= 28; d++) DropdownMenuItem(value: d, child: Text('Ngày $d'))],
                          onChanged: (v) => setState(() => _dayOfMonth = v ?? _dayOfMonth),
                        ),
                      ],
                    ],
                    const SizedBox(height: 12),
                    OutlinedButton.icon(
                      onPressed: _pickTime,
                      icon: const Icon(Icons.access_time_rounded),
                      label: Text('Lúc $timeText'),
                    ),
                    if (_recurring) ...[
                      const SizedBox(height: 12),
                      TextField(
                        controller: _maxRuns,
                        keyboardType: TextInputType.number,
                        onChanged: (_) => setState(() {}),
                        decoration: const InputDecoration(
                          labelText: 'Số lần tối đa (không bắt buộc)',
                          prefixIcon: Icon(Icons.tag_rounded),
                        ),
                      ),
                    ],
                    if (whenError != null) ...[
                      const SizedBox(height: 8),
                      Text(whenError, style: TextStyle(color: theme.colorScheme.error)),
                    ],
                    const SizedBox(height: 10),
                    Text(
                      'Giờ Việt Nam. Mỗi lần chạy vẫn kiểm số dư, hạn mức và phí như một giao dịch thường. '
                      'Lỗi 3 lần liên tiếp thì lịch tự tạm dừng.',
                      style: theme.textTheme.bodySmall,
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 20),
            PrimaryButton(label: 'Tiếp tục', icon: Icons.lock_rounded, onPressed: valid ? _continue : null),
          ],
        ),
      ),
    );
  }
}
