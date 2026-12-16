import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/screens/video_swap_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';
import 'package:turboswap/widgets/side_by_side_viewer.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  /// Taps a named section on the bar. The bar is tap-only by design: the swipeable switcher
  /// was shipped once and reverted at the owner's request (build 1.1.0.29c).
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

  test('quality default applies only when preference is missing', () {
    expect(const AppSettingsModel().defaultVideoKeyframe, 5);
    expect(AppSettingsModel.fromMap({}).defaultVideoKeyframe, 5);
    expect(AppSettingsModel.fromMap({'defaultVideoKeyframe': 7}).defaultVideoKeyframe, 7);
  });

  testWidgets('strict preset overrides an existing recipe for this render', (tester) async {
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const events = MethodChannel('com.neroturbo.swap/video_events');
    messenger.setMockMethodCallHandler(events, (_) async => null);
    addTearDown(() => messenger.setMockMethodCallHandler(events, null));
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final key = GlobalKey<VideoSwapScreenState>();
    await tester.pumpWidget(MaterialApp(home: Scaffold(body: VideoSwapScreen(
      key: key,
      settings: const AppSettingsModel(defaultVideoKeyframe: 3),
      studio: const StudioSnapshot(),
      coreModelsReady: true,
      onVaultUpdated: () {},
      onOpenGallery: () {},
    ))));
    await tester.pumpAndSettle();
    key.currentState!.applyReuseRecipe({'settings': {
      'keyframeInterval': 7,
      'opticalFlowTracking': true,
      'temporalOccReuse': true,
      'keepOcclusion': true,
    }});
    await tester.pumpAndSettle();
    // Build 120. Profiles, the strict preset and the engine knobs are on the ENGINE panel.
    //
    // This test used to open Quality and look for them there - and it passed, because Quality
    // and Engine both rendered the same `_engineCard` widget. The owner opened the app, saw two
    // identical panels and called it copy-paste. He was right, and this test was the reason it
    // never showed up as a failure: it asserted the duplicate instead of the design. Engine and
    // Quality are genuinely different cards now; the knobs belong to Engine.
    await openSection(tester, 'Engine');
    await tester.pumpAndSettle();
    final engineCard = find.text('Swap Engine, Resolution & Tracking');
    // Applying a saved recipe opens the engine card, so nothing needs tapping here.
    await tester.ensureVisible(engineCard);
    await tester.pumpAndSettle();
    final button = find.text('Apply strict quality');
    await tester.ensureVisible(button);
    await tester.pumpAndSettle();
    // A saved recipe asking for 7 is clamped to the 6-frame cap. This assertion used to
    // read '7 frames' because the ceiling was 20; the cap is the point of this change.
    expect(find.text('6 frames'), findsOneWidget);
    expect(tester.widget<FilterChip>(find.widgetWithText(FilterChip, 'Reuse occlusion mask')).selected, isTrue);
    await tester.tap(button);
    await tester.pumpAndSettle();
    expect(find.text('1 frame'), findsOneWidget);
    expect(tester.widget<FilterChip>(find.widgetWithText(FilterChip, 'Reuse occlusion mask')).selected, isFalse);
    expect(tester.takeException(), isNull);
  });
  testWidgets('profiles start at Fast and manual adjustments select Custom', (tester) async {
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const events = MethodChannel('com.neroturbo.swap/video_events');
    messenger.setMockMethodCallHandler(events, (_) async => null);
    addTearDown(() => messenger.setMockMethodCallHandler(events, null));
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(MaterialApp(home: Scaffold(body: VideoSwapScreen(
      settings: const AppSettingsModel(), studio: const StudioSnapshot(), coreModelsReady: true,
      onVaultUpdated: () {}, onOpenGallery: () {},
    ))));
    await tester.pumpAndSettle();
    // Build 120. Profile chips live on the Engine panel, which is where they belong: they set
    // resolution, keyframe reuse and tracking - engine concerns, not blending concerns.
    await openSection(tester, 'Engine');
    await tester.pumpAndSettle();
    final fast = find.widgetWithText(ChoiceChip, 'Fast');
    await tester.ensureVisible(fast); await tester.pumpAndSettle();
    expect(tester.widget<ChoiceChip>(fast).selected, isTrue);
    await tester.tap(find.widgetWithText(ChoiceChip, 'Quality')); await tester.pumpAndSettle();
    expect(tester.widget<ChoiceChip>(find.widgetWithText(ChoiceChip, 'Quality')).selected, isTrue);
    final engine = find.text('Swap Engine, Resolution & Tracking');
    await tester.ensureVisible(engine); await tester.pumpAndSettle();
    // The card starts closed, so this still exercises the disclosure.
    await tester.tap(engine); await tester.pumpAndSettle();
    await tester.ensureVisible(find.widgetWithText(FilterChip, '4-Tap Fast GLES')); await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(FilterChip, '4-Tap Fast GLES')); await tester.pumpAndSettle();
    await tester.ensureVisible(find.text('Custom')); await tester.pumpAndSettle();
    expect(find.text('Custom'), findsOneWidget);
    expect(tester.widget<ChoiceChip>(fast).selected, isFalse);
    expect(find.text('Playback Speed & Ramp'), findsNothing);
    expect(find.text('Audio Studio, BGM Mix & Voice FX'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  testWidgets('the per-render model panel is gone, and nothing replaced it', (tester) async {
    // This test used to drive the "Models for this render" card: expand it, open a dropdown,
    // check that an uninstalled model is greyed out, pick HiFiFace, confirm the stage flipped
    // to Custom. The owner asked for the card to be removed because the same three choices
    // already live in Settings and on Studio.
    //
    // So the assertion inverts rather than disappears. If the card ever comes back by
    // accident, this fails and says so.
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const events = MethodChannel('com.neroturbo.swap/video_events');
    messenger.setMockMethodCallHandler(events, (_) async => null);
    addTearDown(() => messenger.setMockMethodCallHandler(events, null));
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(MaterialApp(
      home: VideoSwapScreen(
        settings: const AppSettingsModel(),
        studio: const StudioSnapshot(),
        coreModelsReady: true,
        models: ModelsSnapshot(
          coreReady: true,
          mirrorUrl: '',
          totalInstalledBytes: 1,
          models: [
            ModelCatalogEntry.fromMap(
                {'id': 'hififace', 'title': 'HiFiFace', 'installed': true}),
          ],
        ),
        onVaultUpdated: () {},
        onOpenGallery: () {},
      ),
    ));
    await tester.pumpAndSettle();
    expect(find.text('Models for this render'), findsNothing);
    expect(find.byTooltip('Show model options'), findsNothing);
    expect(find.text('Face swapper'), findsNothing);
    expect(tester.takeException(), isNull);
  });

  // The owner's phone showed the Video tab's Preview page drawing the preview card twice -
  // two pictures, two live counters, two clip lines. Nothing in the suite noticed, because
  // every assertion asked whether a string was present, never how many times. This one counts.
  testWidgets('the preview card is drawn exactly once on the Preview page', (tester) async {
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const events = MethodChannel('com.neroturbo.swap/video_events');
    messenger.setMockMethodCallHandler(events, (_) async => null);
    addTearDown(() => messenger.setMockMethodCallHandler(events, null));
    tester.view.physicalSize = const Size(800, 1600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(MaterialApp(home: Scaffold(body: VideoSwapScreen(
      settings: const AppSettingsModel(), studio: const StudioSnapshot(), coreModelsReady: true,
      onVaultUpdated: () {}, onOpenGallery: () {},
    ))));
    await tester.pumpAndSettle();
    // Preview is the first section, so it is already showing. With no clip there is nothing to
    // compare, so the card is its empty state - and it must be exactly ONE card. Build 110d
    // stopped routing the empty state through SideBySideViewer, which used to draw a second set
    // of BEFORE/RENDERING headers and a splitter over an empty box underneath the real card.
    expect(find.byType(SideBySideViewer), findsNothing,
        reason: 'an empty clip must not build a side-by-side viewer at all');
    expect(find.text('Tap to pick a target video'), findsOneWidget,
        reason: 'the empty-state prompt appears twice');
    expect(find.text('Before'), findsNothing,
        reason: 'a phantom before/after header was drawn for a clip that does not exist');
    expect(find.text('Rendering'), findsNothing);
    expect(find.textContaining('16:10'), findsNothing);
    expect(tester.takeException(), isNull);
  });
}
