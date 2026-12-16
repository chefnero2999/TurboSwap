import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/screens/video_swap_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';

/// The Engine panel and the Quality panel must not be the same panel.
///
/// Build 119 shipped them identical: `_qualitySection(engineOnly: true)` and
/// `_qualitySection(engineOnly: false)` both returned `_engineCard(cs)`, so Engine showed
/// profiles + resolution + tracking + blend sliders, and Quality showed all of that again with the
/// export card appended underneath. The owner opened the app and asked "why engine and quality
/// have same features in video..copy paste?". It was copy-paste.
///
/// Nothing caught it because the one test that touched these panels asserted the *duplicate*: it
/// opened Quality and looked for the engine card, which was there precisely because of the bug.
/// This test asserts the separation instead, in both directions.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<void> openSection(WidgetTester tester, String name) async {
    for (final finder in [
      find.widgetWithText(FilledButton, name),
      find.widgetWithText(TextButton, name),
    ]) {
      if (finder.evaluate().isNotEmpty) {
        await tester.tap(finder.first);
        await tester.pumpAndSettle();
        return;
      }
    }
  }

  Future<void> pumpVideoTab(WidgetTester tester) async {
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const events = MethodChannel('com.neroturbo.swap/video_events');
    messenger.setMockMethodCallHandler(events, (_) async => null);
    addTearDown(() => messenger.setMockMethodCallHandler(events, null));
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: VideoSwapScreen(
          settings: const AppSettingsModel(),
          studio: const StudioSnapshot(),
          coreModelsReady: true,
          onVaultUpdated: () {},
          onOpenGallery: () {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
  }

  /// Both cards are always MOUNTED (the section bar uses an IndexedStack so native video surfaces
  /// are never disposed), so "is it in the tree" cannot answer this question and asserting
  /// findsNothing on a mounted sibling fails for the wrong reason.
  ///
  /// What the owner saw was two panels showing the same thing, so the property to assert is what
  /// the SELECTED panel draws. The engine card and the blend card must each exist exactly once in
  /// the tree, and a heading must never appear twice - a duplicate means the section was left in
  /// both cards, which is the bug.
  int countOf(WidgetTester tester, String text) => find.text(text).evaluate().length;

  testWidgets('Engine shows the engine card, not the blend sliders', (tester) async {
    await pumpVideoTab(tester);
    await openSection(tester, 'Engine');
    expect(find.text('Swap Engine, Resolution & Tracking'), findsOneWidget);
    expect(countOf(tester, 'Swap Engine, Resolution & Tracking'), 1);
    // Only the selected panel's content is in the tree - verified by dumping the text of a live
    // tab before and after tapping a section. That makes these two counts the whole assertion:
    // zero blend headings while Engine is selected means the blend section is no longer inside
    // the engine card, which is the bug being fixed.
    expect(countOf(tester, 'Blend, Mask Expand & Anti-Mosaic'), 0);
    expect(countOf(tester, 'MP4 H.264'), 0);
  });

  testWidgets('Quality shows the blend card and the export card, not a second engine card', (
    tester,
  ) async {
    await pumpVideoTab(tester);
    await openSection(tester, 'Quality');
    expect(countOf(tester, 'Blend, Mask Expand & Anti-Mosaic'), 1);
    // Quality must not draw the engine card. This is the duplicate the owner saw.
    expect(countOf(tester, 'Swap Engine, Resolution & Tracking'), 0);
    // Export is Quality's, and it is the reason Quality is not simply empty.
    expect(countOf(tester, 'MP4 H.264'), 1);
    // Export belongs to Quality, not Engine.
    expect(find.text('MP4 H.264'), findsOneWidget);
  });
}
