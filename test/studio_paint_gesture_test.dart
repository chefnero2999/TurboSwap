import 'dart:io';
import 'dart:ui' as ui;

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:turboswap/screens/studio_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';
import 'package:turboswap/widgets/sectioned_workspace.dart';

void main() {
  testWidgets('studio brush captures drags inside nested page and list', (
    t,
  ) async {
    final directory = Directory.systemTemp.createTempSync(
      'turboswap-paint-test-',
    );
    addTearDown(() => directory.deleteSync(recursive: true));
    final file = File('${directory.path}/image.png');
    final data = await t.runAsync(() async {
      final rec = ui.PictureRecorder();
      ui.Canvas(rec).drawColor(const Color(0xff808080), ui.BlendMode.src);
      final picture = rec.endRecording();
      final image = await picture.toImage(100, 100);
      final bytes = await image.toByteData(format: ui.ImageByteFormat.png);
      final copy = Uint8List.fromList(bytes!.buffer.asUint8List());
      image.dispose();
      picture.dispose();
      return copy;
    });
    file.writeAsBytesSync(data!);
    const channel = MethodChannel('com.neroturbo.swap/engine');
    var calls = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          if (call.method == 'applyStudioBrushStroke') {
            calls++;
            return {'ok': true, 'resultPath': file.path};
          }
          return null;
        });
    addTearDown(
      () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null),
    );
    t.view.physicalSize = const Size(400, 800);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);
    final target = TargetItemInfo(
      id: 'one',
      index: 0,
      path: file.path,
      resultPath: file.path,
      width: 100,
      height: 100,
      selectedFaceIndex: 0,
      faces: const [],
      ready: true,
      needsManualRescue: false,
      confidence: 1,
      visibleRatio: 1,
    );
    final page = PageController();
    await t.pumpWidget(
      MaterialApp(
        home: PageView(
          controller: page,
          children: [
            StudioScreen(
              settings: const AppSettingsModel(),
              studio: StudioSnapshot(targets: [target]),
              capabilities: const EngineCapabilities(),
              coreModelsReady: true,
              onStudioChanged: (_) {},
              onOpenModelsHub: () {},
              onVaultUpdated: () {},
            ),
            const Text('Other tab'),
          ],
        ),
      ),
    );
    await t.pumpAndSettle();
    // The brush chip lives on the "Tune" page of SectionedWorkspace now, and pages are built
    // lazily, so it does not exist until that page is shown. Navigating through the workspace
    // API rather than by tapping the strip keeps this test about the brush gesture, which is
    // what it was written for - it passed before the layout pass and must keep passing after.
    t.state<SectionedWorkspaceState>(find.byType(SectionedWorkspace)).showSection(2);
    await t.pumpAndSettle();
    final chip = find.byKey(const ValueKey('studio-brush-toggle'));
    await t.ensureVisible(chip);
    await t.pumpAndSettle();
    await t.tap(chip);
    await t.pumpAndSettle();
    await t.drag(find.byType(ListView).first, const Offset(0, 1200));
    await t.pumpAndSettle();
    final canvas = find.byKey(const ValueKey('studio-paint-surface'));
    await Scrollable.ensureVisible(t.element(canvas), alignment: .1);
    await t.pumpAndSettle();
    for (final delta in [const Offset(0, 100), const Offset(-100, 0)]) {
      final before = t.getTopLeft(canvas);
      await t.drag(canvas, delta);
      await t.pumpAndSettle();
      expect(t.getTopLeft(canvas), before);
      expect(page.page, 0);
    }
    expect(calls, greaterThanOrEqualTo(2));
    expect(t.takeException(), isNull);
    await t.pumpWidget(const SizedBox.shrink());
    page.dispose();
  });
}
