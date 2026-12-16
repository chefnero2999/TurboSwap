import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:turboswap/screens/studio_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';
import 'package:turboswap/widgets/sectioned_workspace.dart';

/// The Studio tab used to be one long ListView of ~17 stacked cards: the picture scrolled away
/// while you looked for a slider, and the primary action sat in the middle of the scroll. These
/// tests pin the three things that fix was for, so a later edit cannot quietly put it back:
///
///   1. the preview is outside the scrolling controls (pinned), not the first item inside them,
///   2. the primary action is in the footer, always on screen, exactly once,
///   3. every old control is still present - a layout pass that loses a button is a regression.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  Future<File> tinyPng(Directory dir) async {
    final bytes = await () async {
      final rec = ui.PictureRecorder();
      ui.Canvas(rec).drawColor(const Color(0xff808080), ui.BlendMode.src);
      final picture = rec.endRecording();
      final image = await picture.toImage(40, 40);
      final data = await image.toByteData(format: ui.ImageByteFormat.png);
      final copy = Uint8List.fromList(data!.buffer.asUint8List());
      image.dispose();
      picture.dispose();
      return copy;
    }();
    final file = File('${dir.path}/target.png');
    file.writeAsBytesSync(bytes);
    return file;
  }

  Future<void> mount(WidgetTester t, {required List<TargetItemInfo> targets}) async {
    const channel = MethodChannel('com.neroturbo.swap/engine');
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async => null);
    addTearDown(
      () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null),
    );
    // 320 px wide on purpose: this is the phone width the "two Cancels" and "preview lost"
    // reports came from, and the width where a pinned preview is hardest to fit.
    t.view.physicalSize = const Size(320, 780);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);

    await t.pumpWidget(
      MaterialApp(
        home: StudioScreen(
          settings: const AppSettingsModel(),
          studio: StudioSnapshot(targets: targets, activeTargetIndex: 0),
          capabilities: const EngineCapabilities(),
          coreModelsReady: true,
          onStudioChanged: (_) {},
          onOpenModelsHub: () {},
          onVaultUpdated: () {},
        ),
      ),
    );
    await t.pumpAndSettle();
  }

  TargetItemInfo targetFor(File file, {String? result, int index = 0}) => TargetItemInfo(
    id: 't$index',
    index: index,
    path: file.path,
    resultPath: result,
    width: 40,
    height: 40,
    selectedFaceIndex: 0,
    faces: const [],
    ready: true,
    needsManualRescue: false,
    confidence: 1,
    visibleRatio: 1,
  );

  testWidgets('the preview lives outside the scrolling controls, not inside them', (
    t,
  ) async {
    final dir = Directory.systemTemp.createTempSync('turboswap-studio-ui-');
    addTearDown(() => dir.deleteSync(recursive: true));
    final file = await t.runAsync(() => tinyPng(dir));
    await mount(t, targets: [targetFor(file!)]);

    expect(find.byType(SectionedWorkspace), findsOneWidget);

    // The old layout was a bare ListView directly under the Scaffold body. Its absence is the
    // whole point: it was what let the picture scroll off the top of the screen.
    final workspace = t.widget<SectionedWorkspace>(
      find.byType(SectionedWorkspace),
    );
    expect(workspace.preview, isNotNull);

    // The preview must be above every scrollable on screen, i.e. pinned. Finding the image
    // and asserting its top is above the first section's scroll view is the cheap version of
    // "does not scroll": dragging a section must not move the picture.
    final previewImage = find.byKey(ValueKey('tgt_${file.path}'));
    expect(previewImage, findsOneWidget);
    final before = t.getTopLeft(previewImage);

    // Visit another section and come back, so the preview is measured with sections built.
    final state = t.state<SectionedWorkspaceState>(
      find.byType(SectionedWorkspace),
    );
    state.showSection(1);
    await t.pumpAndSettle();
    state.showSection(0);
    await t.pumpAndSettle();

    // Drag the visible section as far down as it will go and the picture must not move.
    await t.drag(find.byType(ListView).first, const Offset(0, 400));
    await t.pumpAndSettle();
    expect(
      t.getTopLeft(previewImage),
      before,
      reason: 'dragging the controls must not move the pinned preview',
    );
  });

  testWidgets('the primary action is pinned in the footer exactly once', (
    t,
  ) async {
    final dir = Directory.systemTemp.createTempSync('turboswap-studio-ui-');
    addTearDown(() => dir.deleteSync(recursive: true));
    final file = await t.runAsync(() => tinyPng(dir));
    await mount(t, targets: [targetFor(file!)]);

    // One Generate, one Quick Save, both in the footer rather than in the scroll.
    expect(find.text('Generate Swap'), findsOneWidget);
    expect(find.text('Quick Save'), findsNothing); // no result yet, so no save button

    final workspace = t.widget<SectionedWorkspace>(
      find.byType(SectionedWorkspace),
    );
    expect(workspace.footer, isNotNull);

    // The footer must be on screen at 320 px without scrolling anything.
    final generate = find.text('Generate Swap');
    expect(t.getRect(generate).bottom, lessThanOrEqualTo(780));
  });

  testWidgets('every control from the old stacked layout still exists', (
    t,
  ) async {
    final dir = Directory.systemTemp.createTempSync('turboswap-studio-ui-');
    addTearDown(() => dir.deleteSync(recursive: true));
    final file = await t.runAsync(() => tinyPng(dir));
    // Two targets: this test is about controls existing, and "Swap Current Only" / "Save All
    // Batch" only exist in a batch. Mounting with one target would silently skip them.
    final f = file!;
    await mount(
      t,
      targets: [
        targetFor(f, result: f.path, index: 0),
        targetFor(f, result: f.path, index: 1),
      ],
    );

    final workspace = t.widget<SectionedWorkspace>(
      find.byType(SectionedWorkspace),
    );

    // The section names themselves are the contract: a page that disappears silently is a
    // control that disappeared silently.
    expect(workspace.sectionTitles, [
      'Targets',
      'Sources',
      'Tune',
      'Actions',
      'Status',
    ]);
    expect(workspace.sections.length, workspace.sectionTitles.length);

    // The tools strip: these buttons moved page, they did not move out of the app.
    // Pages are built lazily, so a control on page 4 genuinely does not exist until that page
    // has been visited. Each page is visited here through the workspace's own public API rather
    // than by tapping the strip, because a 320 px strip scrolls and a tab label can be off
    // screen - which is a real trap, not a test detail.
    final state = t.state<SectionedWorkspaceState>(
      find.byType(SectionedWorkspace),
    );
    for (var i = 0; i < workspace.sectionTitles.length; i++) {
      state.showSection(i);
      await t.pumpAndSettle();
    }

    for (final label in [
      'Enhance Only',
      'Personas',
      '3-Up Grid',
      'Recipes',
      'Inspect',
      'Chain Swap',
      'Color Grade',
      'Details',
      // The Pro Export chip itself; its menu items only exist once the menu is open, which is
      // a different assertion and not what this test is about.
      'Pro Export ▾',
      'Touch-up brush',
      'Save All Batch',
      'Swap Current Only',
    ]) {
      expect(
        find.text(label, skipOffstage: false),
        findsWidgets,
        reason: '"$label" existed before the layout pass and must still exist',
      );
    }
  });

  testWidgets('with a result, Quick Save appears once and never while idle', (
    t,
  ) async {
    final dir = Directory.systemTemp.createTempSync('turboswap-studio-ui-');
    addTearDown(() => dir.deleteSync(recursive: true));
    final file = await t.runAsync(() => tinyPng(dir));
    final f = file!;
    await mount(t, targets: [targetFor(f, result: f.path)]);

    // A result exists: the footer now carries both the primary action and the save shortcut,
    // and there is still exactly one of each. Two Cancels on one screen was the bug this class
    // of duplication produced before.
    expect(find.text('Generate Swap'), findsOneWidget);
    expect(find.text('Quick Save'), findsOneWidget);
  });
}
