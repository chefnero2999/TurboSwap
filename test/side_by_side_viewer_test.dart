import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'package:turboswap/widgets/side_by_side_viewer.dart';

/// The preview used to be wrong in a way nothing caught.
///
/// Build 118 shipped a Video tab whose whole Engine section was an empty `Column`. It compiled,
/// it analyzed clean, and it went out. The same class of bug produced the crowded preview the
/// owner circled: the engine published one stitched picture and the tab drew it as a single pane,
/// so the screen showed two "before"s and each real picture was a quarter of the width.
///
/// So these tests assert the property that actually broke - how many pictures are drawn, and how
/// each one is fitted - rather than "it rendered something".
void main() {
  // A 1x1 transparent PNG. Real dimensions do not matter to a layout assertion; what matters is
  // that the viewer has content to draw, because with none it correctly shows the placeholder.
  final Uint8List pixel = base64Decode(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  );

  Widget wrap(Widget child) => MaterialApp(home: Scaffold(body: child));

  group('pane count follows the mode', () {
    testWidgets('Before mode draws ONE picture, not a split', (tester) async {
      await tester.pumpWidget(wrap(SideBySideViewer(
        previewMode: 'Before',
        beforeBytes: pixel,
        afterBytes: pixel,
        beforeLabel: 'Before',
        afterLabel: 'After',
      )));
      await tester.pump();
      // One pane means exactly one image on screen. Two here would be the always-on split coming
      // back, which the owner asked to be removed twice.
      expect(find.byType(Image), findsOneWidget);
      expect(find.text('Before'), findsOneWidget);
      expect(find.text('After'), findsNothing);
    });

    testWidgets('After mode draws ONE picture, the result', (tester) async {
      await tester.pumpWidget(wrap(SideBySideViewer(
        previewMode: 'After',
        beforeBytes: pixel,
        afterBytes: pixel,
        beforeLabel: 'Before',
        afterLabel: 'After',
      )));
      await tester.pump();
      expect(find.byType(Image), findsOneWidget);
      expect(find.text('After'), findsOneWidget);
      expect(find.text('Before'), findsNothing);
    });

    testWidgets('Side by side draws both panes', (tester) async {
      await tester.pumpWidget(wrap(SideBySideViewer(
        previewMode: 'Side by side',
        beforeBytes: pixel,
        afterBytes: pixel,
        beforeLabel: 'Before',
        afterLabel: 'Rendering',
      )));
      await tester.pump();
      expect(find.byType(Image), findsNWidgets(2));
      expect(find.text('Before'), findsOneWidget);
      expect(find.text('Rendering'), findsOneWidget);
    });
  });

  group('fit', () {
    // A framed half is one side of an already-split frame. Its aspect ratio matches the pane, so
    // filling the pane shows the whole picture. "contain" inside half the width would letterbox it
    // into a narrow strip - a small picture in the middle of a black box.
    testWidgets('framed halves fill their pane', (tester) async {
      await tester.pumpWidget(wrap(SideBySideViewer(
        previewMode: 'Side by side',
        panesAreFramedHalves: true,
        beforeBytes: pixel,
        afterBytes: pixel,
        beforeLabel: 'Before',
        afterLabel: 'Rendering',
      )));
      await tester.pump();
      final images = tester.widgetList<Image>(find.byType(Image)).toList();
      expect(images, hasLength(2));
      expect(images.every((i) => i.fit == BoxFit.cover), isTrue);
    });

    // An ordinary pair - two different pictures, the before clip and the after clip - must never
    // be cropped, because a crop is exactly what a comparison cannot tolerate.
    testWidgets('an ordinary pair is contained, never cropped', (tester) async {
      await tester.pumpWidget(wrap(SideBySideViewer(
        previewMode: 'Side by side',
        beforeBytes: pixel,
        afterBytes: pixel,
      )));
      await tester.pump();
      final images = tester.widgetList<Image>(find.byType(Image)).toList();
      expect(images, hasLength(2));
      expect(images.every((i) => i.fit == BoxFit.contain), isTrue);
    });
  });

  testWidgets('an empty viewer shows its placeholder', (tester) async {
    await tester.pumpWidget(wrap(const SideBySideViewer(
      placeholder: Text('Tap to pick a target video'),
    )));
    await tester.pump();
    expect(find.text('Tap to pick a target video'), findsOneWidget);
    expect(find.byType(Image), findsNothing);
  });
}
