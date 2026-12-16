import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:turboswap/model_credits.dart';
import 'package:turboswap/screens/about_screen.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('model inventory has unique, nonempty entries and distinguishes V2', () {
    expect(modelCredits.length, 17);
    expect(modelCredits.map((x) => x.file).toSet().length, modelCredits.length);
    expect(modelCredits.every((x) => x.file.isNotEmpty && x.credit.isNotEmpty &&
        x.source.startsWith('https://') && x.status.isNotEmpty), isTrue);
    expect(modelCredits.map((x) => x.file), containsAll(['identity.onnx', 'predictor.onnx', 'dynamic_swap.onnx', 'xseg.onnx']));
  });
  testWidgets('About displays per-model credits and unresolved rights on a narrow screen', (t) async {
    const channel = MethodChannel('com.neroturbo.swap/engine');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel, (call) async => <String, dynamic>{});
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    t.view.physicalSize = const Size(320, 640); t.view.devicePixelRatio = 1;
    addTearDown(t.view.resetPhysicalSize); addTearDown(t.view.resetDevicePixelRatio);
    await t.pumpWidget(const MaterialApp(home: AboutScreen())); await t.pumpAndSettle();
    await t.scrollUntilVisible(find.text('arcface_w600k_r50.onnx'), 300); await t.pumpAndSettle();
    expect(find.textContaining('redistribution rights not yet verified'), findsWidgets);
    await t.scrollUntilVisible(find.text('dynamic_swap.onnx'), 300); await t.pumpAndSettle();
    expect(find.text('dynamic_swap.onnx'), findsOneWidget);
    expect(t.takeException(), isNull);
  });
  testWidgets('About discloses synthetic media and lists the runtime credits', (t) async {
    const channel = MethodChannel('com.neroturbo.swap/engine');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel, (call) async => <String, dynamic>{});
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    t.view.physicalSize = const Size(400, 2600);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);
    await t.pumpWidget(const MaterialApp(home: AboutScreen()));
    await t.pumpAndSettle();

    // The disclosure and the runtime credits both have to be reachable, not just present in
    // a source file: an unrendered notice satisfies nobody.
    await t.scrollUntilVisible(find.text('Synthetic media'), 300);
    expect(find.text('Synthetic media'), findsOneWidget);
    expect(find.textContaining('AI-generated'), findsOneWidget);

    await t.scrollUntilVisible(find.text('ONNX Runtime'), 300);
    expect(find.text('ONNX Runtime'), findsOneWidget);
    expect(find.text('AndroidX'), findsOneWidget);
    // The pointer to the full notices file, so a reader can find the long version.
    await t.scrollUntilVisible(find.textContaining('MODEL_LICENCES'), 300);
    expect(find.textContaining('MODEL_LICENCES'), findsOneWidget);
  });
}
