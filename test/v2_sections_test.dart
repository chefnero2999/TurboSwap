import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/screens/v2_swap_screen.dart';

/// Build 1.1.0.30f - the V2 tab's sections, and the two controls that claimed work they did
/// not do.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.neroturbo.swap/v2');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  void mock(Future<dynamic> Function(MethodCall call) f) {
    messenger.setMockMethodCallHandler(channel, f);
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
  }

  Future<void> screen(WidgetTester tester) async {
    tester.view.physicalSize = const Size(900, 1600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(
      const MaterialApp(home: Scaffold(body: V2SwapScreen())),
    );
    await tester.pumpAndSettle();
  }

  /// Taps a named section. Build 114's bar is a row of buttons, not a TabBar, and it is
  /// tap-only - there is no swipe between sections to fall back on.
  Future<void> open(WidgetTester tester, String section) async {
    for (final f in [
      find.widgetWithText(FilledButton, section),
      find.widgetWithText(TextButton, section),
    ]) {
      if (f.evaluate().isNotEmpty) {
        await tester.tap(f.first);
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 350));
        return;
      }
    }
  }

  testWidgets('there is no Notes section, and no empty progress panel before a render',
      (
    t,
  ) async {
    mock((c) async => c.method == 'state' ? <String, dynamic>{} : null);
    await screen(t);
    // Build 114. The two rules that motivated these assertions still hold; the third changed
    // and is now asserted as it actually is.
    //
    // "Notes" was a privacy paragraph given a workflow step's place in a page switcher. It is
    // not a heading anywhere, and it did not come back with the section bar.
    expect(find.text('Notes'), findsNothing);
    // An empty progress report is a block you learn to skip, so nothing renders one before
    // there is a render to report.
    expect(find.textContaining('Swap coverage'), findsNothing);
    //
    // This used to assert that every control was on one scroll and NOT behind a tab - which was
    // true only because the page switcher had been reverted in 1.1.0.29c. The owner has since
    // asked for the sections back with the swipe removed, so the tab is sectioned again and a
    // control appears once its section is opened. Both rules above still pass because neither
    // "Notes" nor an empty progress report is a section.
    expect(find.text('Render'), findsOneWidget);
    expect(find.text('Faces'), findsOneWidget);
    expect(find.text('Quality'), findsOneWidget);
    expect(find.text('Trim'), findsOneWidget);
    expect(find.text('Status'), findsOneWidget);
    // The bar is tap-only: a page swiped from under the user was the .29c complaint.
    expect(find.byType(PageView), findsNothing);
    // The first section is Render, and it holds the source and target actions.
    expect(find.text('Source'), findsOneWidget);
  });

  testWidgets('the privacy note is still on screen, under the picture', (t) async {
    mock((c) async => c.method == 'state' ? <String, dynamic>{} : null);
    await screen(t);
    // Removing the page must not remove the sentence.
    expect(
      find.textContaining('Everything stays on this device'),
      findsOneWidget,
    );
  });

  testWidgets('the eye-band switch reaches the render it claims to change', (
    t,
  ) async {
    // Owner's review: "Keep the target's brows and lashes" is inert on the path it claims.
    // Build 114 corrected a second, worse error here: the sheet said the guard was video-only
    // and that the still render had no eye band, but MainActivity passed `eyeGuard` into the
    // photo render too, so the claim was simply false. The switch is now offered on both paths
    // and defaults OFF, which is what this asserts: untouched means false, not true.
    Map? renderArgs;
    final png = base64Decode(
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=',
    );
    mock((c) async {
      if (c.method == 'state') {
        return {
          'source': {'faces': 1},
          'target': {'faces': 1},
        };
      }
      if (c.method == 'modelStatus') return {'installed': true};
      if (c.method == 'renderPreview') {
        renderArgs = c.arguments as Map;
        return {'preview': png, 'width': 640, 'height': 480};
      }
      if (c.method == 'savePhoto') return {'ok': true};
      return null;
    });
    await screen(t);
    await t.tap(find.text('Photo'));
    await t.pumpAndSettle();
    await open(t, 'Quality');
    // The switch exists on the Photo path too, because the native side honours it there.
    expect(find.text('Keep the target\'s brows and lashes'), findsOneWidget);

    await open(t, 'Render');
    await t.pumpAndSettle();
    // The footer sits outside the panels, so the render action is reachable from any section.
    await t.tap(find.text('Render V2 photo'));
    await t.pumpAndSettle();
    // Off unless the user turns it on. Build 113 sent true here even when untouched.
    expect(renderArgs?['eyeGuard'], false);
  });
}
