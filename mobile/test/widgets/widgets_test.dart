import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mock_wallet/app/theme.dart';
import 'package:mock_wallet/presentation/widgets/common.dart';
import 'package:mock_wallet/presentation/widgets/pin_pad.dart';

Widget _host(Widget child) => MaterialApp(
  theme: buildTheme(Brightness.light),
  home: Scaffold(body: Center(child: child)),
);

void main() {
  testWidgets('PrimaryButton is disabled and shows a spinner while loading (no double submit)', (tester) async {
    var taps = 0;
    await tester.pumpWidget(_host(PrimaryButton(label: 'Gửi', loading: true, onPressed: () => taps++)));

    expect(find.byType(CircularProgressIndicator), findsOneWidget);
    expect(find.text('Gửi'), findsNothing);
    expect(tester.widget<FilledButton>(find.byType(FilledButton)).onPressed, isNull);
    await tester.tap(find.byType(FilledButton));
    expect(taps, 0);
  });

  testWidgets('PrimaryButton calls onPressed when idle', (tester) async {
    var taps = 0;
    await tester.pumpWidget(_host(PrimaryButton(label: 'Gửi', onPressed: () => taps++)));
    await tester.tap(find.text('Gửi'));
    expect(taps, 1);
  });

  testWidgets('NumberPad appends digits, stops at 6, backspace removes one', (tester) async {
    var value = '';
    await tester.pumpWidget(
      _host(
        StatefulBuilder(
          builder: (context, setState) => SizedBox(
            width: 360,
            child: NumberPad(value: value, onChanged: (v) => setState(() => value = v)),
          ),
        ),
      ),
    );

    for (final d in ['1', '3', '5', '7', '9', '0', '2']) {
      await tester.tap(find.text(d));
      await tester.pump();
    }
    expect(value, '135790'); // 7th digit ignored

    await tester.tap(find.byIcon(Icons.backspace_outlined));
    await tester.pump();
    expect(value, '13579');
  });

  testWidgets('NumberPad ignores taps when disabled (request in flight)', (tester) async {
    var value = '';
    await tester.pumpWidget(
      _host(
        SizedBox(
          width: 360,
          child: NumberPad(value: value, enabled: false, onChanged: (v) => value = v),
        ),
      ),
    );
    await tester.tap(find.text('1'));
    expect(value, '');
  });

  testWidgets('AmountField groups thousands while typing', (tester) async {
    final c = TextEditingController();
    await tester.pumpWidget(_host(SizedBox(width: 360, child: AmountField(controller: c))));
    await tester.enterText(find.byType(TextField), '1250000');
    expect(c.text, '1.250.000');
  });
}
