import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:turboswap/widgets/result_details_sheet.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('V2 report is shown and copied with fields and without media paths', (tester) async {
    String? copied;
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') copied = (call.arguments as Map)['text'] as String;
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(SystemChannels.platform, null));
    await tester.pumpWidget(MaterialApp(home: Scaffold(body: Builder(builder: (context) =>
      TextButton(onPressed: () => ResultDetailsSheet.show(context,
        title: 'V2 video', subtitle: '', type: 'video', meta: {
          'v2Report': {'Frames processed': 100, 'Frames swapped': 80, 'Detector': 'Fast'}
        }), child: const Text('Open'))))));
    await tester.tap(find.text('Open'));
    await tester.pumpAndSettle();
    expect(find.text('V2 Render Report'), findsOneWidget);
    expect(find.text('Frames swapped'), findsOneWidget);
    await tester.tap(find.text('Copy Details'));
    await tester.pump();
    expect(copied, contains('[V2 Render Report]'));
    expect(copied, contains('Frames swapped: 80'));
    expect(copied, isNot(contains('content://')));
  });
}
