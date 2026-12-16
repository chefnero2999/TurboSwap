import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/screens/v2_swap_screen.dart';


/// The source picker is a modal sheet. With the page behind it built (single scrolling column,
/// not a page switcher) a bare text finder matches the inline source list as well, so these
/// assertions have to say which of the two they mean.
Finder inSheet(String text) => find.descendant(
      of: find.byType(BottomSheet),
      matching: find.text(text),
      skipOffstage: false,
    );

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.neroturbo.swap/v2');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  Future<void> screen(WidgetTester tester, {bool narrow = false}) async {
    tester.view.physicalSize = narrow
        ? const Size(320, 640)
        : const Size(800, 1600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(
      const MaterialApp(home: Scaffold(body: V2SwapScreen())),
    );
    await tester.pumpAndSettle();
  }

  /// Walks the section switcher to a named page. The tab is sectioned now, so a control is
  /// only on screen once its page is selected - reaching for it the way a user does keeps these
  /// tests honest instead of asserting against widgets that were never visible.
  /// Brings [target] into view, the way a user does.
  ///
  /// Build 114 put the tab back on named sections - Render | Faces | Quality | Trim | Status -
  /// so a control is only painted once its section is selected. This helper therefore taps the
  /// section bar first, then scrolls inside that panel if the control is further down.
  ///
  /// Note what did NOT come back: there is no swipe between sections. The bar is tap-only,
  /// because the swipeable switcher was shipped once and reverted (1.1.0.29c).
  Future<void> open(WidgetTester tester, String target) async {
    // The bar labels are the section names. A control is named after what it does, so try each
    // section in turn until the target is on screen; that is exactly the user's own search.
    const sections = ['Render', 'Faces', 'Quality', 'Trim', 'Status'];
    for (final section in sections) {
      final tab = find.widgetWithText(FilledButton, section);
      final unsel = find.widgetWithText(TextButton, section);
      try {
        if (tab.evaluate().isNotEmpty) {
          await tester.tap(tab.first);
        } else if (unsel.evaluate().isNotEmpty) {
          await tester.tap(unsel.first);
        }
        await tester.pumpAndSettle();
      } catch (_) {}
      if (find.text(target).evaluate().isNotEmpty) break;
    }
    final f = find.text(target);
    if (f.evaluate().isEmpty) return;
    try {
      await tester.scrollUntilVisible(f, 220,
          scrollable: find.byType(Scrollable).last, maxScrolls: 40);
    } catch (_) {
      return;
    }
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 350));
  }


  /// Back to the top of the column.
  ///
  /// The tab is one lazy ListView now: the render summary and status message live directly under
  /// the preview, so after tapping an action in the footer the message is off screen and not
  /// built. Scrolling back is what a user does too.
  Future<void> toTop(WidgetTester tester) async {
    final sc = find.byType(Scrollable).first;
    for (var i = 0; i < 12; i++) {
      await tester.drag(sc, const Offset(0, 600));
      await tester.pump();
    }
    // No pumpAndSettle: a render in progress keeps an indeterminate indicator animating, so
    // "settled" never arrives - the same reason the tests elsewhere use pump() during a render.
    await tester.pump(const Duration(milliseconds: 100));
  }

  void mock(Future<dynamic> Function(MethodCall call) f) {
    messenger.setMockMethodCallHandler(channel, f);
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
  }

  testWidgets(
    'compact workspace shows preview and side by side selectors, render gated',
    (t) async {
      mock((c) async => c.method == 'state' ? <String, dynamic>{} : null);
      await screen(t, narrow: true);
      expect(find.text('V2 Swap'), findsOneWidget);
      expect(find.text('Tap to choose a target video'), findsOneWidget);
      // Source and Target video are a Row in the render section and are on screen immediately in
      // the single-column layout, so they are asserted before any scrolling happens.
      expect(find.text('Source'), findsOneWidget);
      expect(find.text('Target video'), findsOneWidget);
      await open(t, 'Manage source photos');
      expect(find.text('Manage source photos'), findsOneWidget);
      await open(t, 'Render V2 video');
      expect(
        t
            .widget<FilledButton>(
              find.widgetWithText(FilledButton, 'Render V2 video'),
            )
            .onPressed,
        isNull,
      );
      expect(find.text('Still-photo tools'), findsNothing);
      // Source and Target video sit side by side in one Row, Source first. That ordering was
      // already asserted above, before any scrolling - repeating it here would only depend on
      // where a 320 px viewport happens to be scrolled to.
      expect(t.takeException(), isNull);
    },
  );
  testWidgets(
    'more than four same-person photo slots use independent roles and can clear',
    (t) async {
      final slots = <String, dynamic>{};
      final calls = <String>[];
      mock((c) async {
        if (c.method == 'state') return slots;
        if (c.method == 'pickImage') {
          final role = c.arguments['role'] as String;
          calls.add('pick:$role');
          slots[role] = {'faces': 1};
          return {'state': Map.of(slots)};
        }
        if (c.method == 'clear') {
          final role = c.arguments['role'] as String;
          calls.add('clear:$role');
          slots.remove(role);
          return Map.of(slots);
        }
        return null;
      });
      await screen(t);
      await open(t, 'Source');
      await t.tap(find.text('Source'));
      await t.pumpAndSettle();
      expect(inSheet('Photo 1'), findsOneWidget);
      await t.tap(find.text('Photo 1'));
      await t.pumpAndSettle();
      await t.tap(find.text('Photo 2'));
      await t.pumpAndSettle();
      for (var i = 3; i <= 6; i++) {
        await t.ensureVisible(find.text('Photo $i'));
        await t.tap(find.text('Photo $i'));
        await t.pumpAndSettle();
      }
      expect(
        calls,
        containsAll([
          'pick:source',
          'pick:source2',
          'pick:source5',
          'pick:source6',
        ]),
      );
      // Two clear buttons share this tooltip: one in the modal sheet, one in the inline list
      // that the single-column layout now keeps built behind it. Target the sheet's.
      await t.ensureVisible(find.byTooltip('Clear Photo 2').last);
      await t.tap(find.byTooltip('Clear Photo 2').last);
      await t.pumpAndSettle();
      expect(calls, contains('clear:source2'));
      await t.tap(
        find.text('V2 Swap'),
        warnIfMissed: false,
      ); // sheet remains independent
      expect(t.takeException(), isNull);
    },
  );
  testWidgets('target is chosen via single V2 video picker and gate opens', (
    t,
  ) async {
    mock((c) async {
      if (c.method == 'state') {
        return {
          'source': {'faces': 1},
        };
      }
      if (c.method == 'modelStatus') return {'installed': true};
      if (c.method == 'pickVideo') {
        return {
          'state': {'selected': true, 'width': 928, 'height': 1664},
        };
      }
      return null;
    });
    await screen(t);
    await t.tap(find.text('Target video'));
    await t.pumpAndSettle();
    expect(find.text('1 selected'), findsOneWidget);
    expect(
      t
          .widget<FilledButton>(
            find.widgetWithText(FilledButton, 'Render V2 video'),
          )
          .onPressed,
      isNotNull,
    );
    // Picking a clip asks for a fresh trim-preview frame on a 320 ms debounce. Let it fire
    // here: leaving it pending trips the framework's "a Timer is still pending" check, which
    // reads as a product failure when it is only a test that finished a frame too early.
    await t.pump(const Duration(milliseconds: 400));
    await t.pumpAndSettle();
  });
  testWidgets('short test render sends explicit flag and reports test output', (
    t,
  ) async {
    Map? args;
    mock((c) async {
      if (c.method == 'state') {
        return {
          'source': {'faces': 1},
        };
      }
      if (c.method == 'modelStatus') return {'installed': true};
      if (c.method == 'videoStatus') return {'selected': true};
      if (c.method == 'renderVideo') {
        args = Map.of(c.arguments as Map);
        return {
          'ok': true,
          'savedToAppGallery': true,
          'partial': true,
          'testClip': true,
        };
      }
      return null;
    });
    await screen(t, narrow: true);
    // The test-clip action lives in the render footer at the foot of the column. The footer is
    // no longer pinned - the page switcher that pinned it was reverted - so it is scrolled to.
    await open(t, '5s test');
    await t.tap(find.text('5s test'));
    await t.pumpAndSettle();
    expect(args?['testClip'], true);
    expect(args?['modelThreads'], 4);
    expect(args?['smoothLandmarks'], false, reason: 'defaults off');
    // Turned-angle tracking is on by default now: a steeply turned head used to be dropped for
    // the whole shot, and the recovery window is long enough to cover a sustained turn.
    expect(args?['recoverPartialLandmarks'], true, reason: 'defaults on');
    await toTop(t);
    expect(
      find.text('Short V2 test clip saved to App Gallery.'),
      findsOneWidget,
    );
    expect(t.takeException(), isNull);
  });
  testWidgets('turned-angle tracking is on by default, toggleable, and disabled by lock', (
    t,
  ) async {
    Map? args;
    mock((c) async {
      if (c.method == 'state') {
        return {
          'source': {'faces': 1},
        };
      }
      if (c.method == 'modelStatus') return {'installed': true};
      if (c.method == 'videoStatus') return {'selected': true};
      if (c.method == 'renderVideo') {
        args = Map.of(c.arguments as Map);
        return {'savedToAppGallery': true};
      }
      return null;
    });
    await screen(t);
    await t.tap(find.byTooltip('V2 settings'));
    await t.pumpAndSettle();
    final title = find.text('Turned-angle tracking');
    await t.ensureVisible(title);
    final tile = find.ancestor(
      of: title,
      matching: find.byType(SwitchListTile),
    );
    // Starts ON: this is a shipped capability now, not an experiment. The test walks it off
    // then back on, which is still the point — the switch has to work in both directions.
    expect(t.widget<SwitchListTile>(tile).value, true);
    await t.tap(title);
    await t.pumpAndSettle();
    expect(t.widget<SwitchListTile>(tile).value, false);
    await t.tap(title);
    await t.pumpAndSettle();
    expect(t.widget<SwitchListTile>(tile).value, true);
    await t.binding.handlePopRoute();
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('V2 settings'));
    await t.pumpAndSettle();
    await t.ensureVisible(find.text('Lock first face'));
    await t.tap(find.text('Lock first face'));
    await t.pumpAndSettle();
    await t.ensureVisible(title);
    // Locking disables the recovery switch, regardless of its own value.
    expect(t.widget<SwitchListTile>(tile).onChanged, isNull);
    await t.binding.handlePopRoute();
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('V2 settings'));
    await t.pumpAndSettle();
    await t.ensureVisible(find.text('Lock first face'));
    await t.tap(find.text('Lock first face'));
    await t.pumpAndSettle();
    await t.binding.handlePopRoute();
    await t.pumpAndSettle();
    await t.tap(find.text('Render V2 video'));
    await t.pumpAndSettle();
    // The switch was walked off and back on, and the lock was released, so the turn-time
    // completion must reach the native call enabled.
    expect(args?['recoverPartialLandmarks'], true,
        reason: 'the toggle was left on and the lock was released');
    expect(args?['lockFirstFace'], false);
    expect(t.takeException(), isNull);
  });
  testWidgets(
    'fast detection and CPU thread choice are explicit and sent to V2',
    (t) async {
      Map? renderArgs;
      mock((c) async {
        if (c.method == 'state') {
          return {
            'source': {'faces': 1},
          };
        }
        if (c.method == 'modelStatus') {
          return {'installed': true, 'protectionPresent': true};
        }
        if (c.method == 'videoStatus') return {'selected': true};
        if (c.method == 'renderVideo') {
          renderArgs = c.arguments as Map;
          return {'savedToAppGallery': true};
        }
        return null;
      });
      await screen(t);
      await t.tap(find.byTooltip('V2 settings'));
      await t.pumpAndSettle();
      expect(find.text('Standard'), findsNothing);
      await t.tap(find.text('Lock first face'));
      await t.pumpAndSettle();
      await t.ensureVisible(find.text('Smooth face landmarks'));
      expect(
        t
            .widget<SwitchListTile>(
              find.ancestor(
                of: find.text('Smooth face landmarks'),
                matching: find.byType(SwitchListTile),
              ),
            )
            .value,
        false,
        reason: 'V2 experiments default off',
      );
      await t.tap(find.text('Smooth face landmarks'));
      await t.pumpAndSettle();
      expect(
        t
            .widget<SwitchListTile>(
              find.ancestor(
                of: find.text('Smooth face landmarks'),
                matching: find.byType(SwitchListTile),
              ),
            )
            .value,
        true,
      );
      // Fast face detection and Smaller detector input are ON by default (the measured defaults
      // asked for in build 116), so this rule is no longer "tap to turn on". Tapping them here
      // would turn them OFF and then assert on. Asserting they start on is the stronger check:
      // it pins the default itself, which is the thing that regressed the old version of this
      // test without failing it.
      for (final label in const ['Fast face detection', 'Smaller detector input']) {
        await t.ensureVisible(find.text(label));
        final tile = t.widget<SwitchListTile>(
          find.ancestor(of: find.text(label), matching: find.byType(SwitchListTile)),
        );
        expect(tile.value, isTrue, reason: '$label ships on by default');
      }
      await t.ensureVisible(find.text('Try foreground protection'));
      await t.tap(find.text('Try foreground protection'));
      await t.pumpAndSettle();
      await t.ensureVisible(find.text('Preserve model mask gaps'));
      await t.tap(find.text('Preserve model mask gaps'));
      await t.pumpAndSettle();
      await t.ensureVisible(find.text('Keep target mouth'));
      await t.tap(find.text('Keep target mouth'));
      await t.pumpAndSettle();
      await t.ensureVisible(find.text('Record performance snapshots'));
      await t.tap(find.text('Record performance snapshots'));
      await t.pumpAndSettle();
      await t.ensureVisible(find.text('Release source models during video'));
      await t.tap(find.text('Release source models during video'));
      await t.pumpAndSettle();
      await t.ensureVisible(find.byType(DropdownButton<int>));
      await t.tap(find.byType(DropdownButton<int>));
      await t.pumpAndSettle();
      await t.tap(find.text('8').last);
      await t.pumpAndSettle();
      await t.binding.handlePopRoute();
      await t.pumpAndSettle();
      await t.tap(find.text('Render V2 video'));
      await t.pumpAndSettle();
      expect(renderArgs?['fastDetector'], true);
      expect(renderArgs?['smallDetectorInput'], true);
      expect(renderArgs?['preserveTargetMouth'], true);
      expect(renderArgs?['preserveMaskGaps'], true);
      expect(renderArgs?['releaseVideoPreparation'], true);
      expect(renderArgs?['measurePerformance'], true);
      expect(renderArgs?['protectForeground'], true);
      expect(renderArgs?['modelThreads'], 8);
      expect(renderArgs?['lockFirstFace'], true);
      expect(renderArgs?['smoothLandmarks'], true);
      expect(find.textContaining('saved to App Gallery'), findsOneWidget);
    },
  );
  testWidgets('missing foreground model explains how to open Models Hub', (
    t,
  ) async {
    var opened = false;
    mock((c) async {
      if (c.method == 'state') return <String, dynamic>{};
      if (c.method == 'modelStatus') {
        return {'installed': true, 'protectionPresent': false};
      }
      return null;
    });
    await t.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: V2SwapScreen(onOpenModelsHub: () => opened = true),
        ),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('V2 settings'));
    await t.pumpAndSettle();
    await t.scrollUntilVisible(
      find.text('Get foreground model in Models Hub'),
      200,
      scrollable: find
          .descendant(
            of: find.byType(ListView).last,
            matching: find.byType(Scrollable),
          )
          .first,
    );
    final option = t.widget<SwitchListTile>(
      find.ancestor(
        of: find.text('Try foreground protection'),
        matching: find.byType(SwitchListTile),
      ),
    );
    expect(option.onChanged, isNull);
    // Tap the button widget itself, not its label. Scrolling can leave the label's text box
    // straddling the sheet edge, and a miss on a TextButton.icon throws "No Material widget
    // found" instead of simply missing, which reads like a product bug in the log.
    // Invoke the button's own callback rather than tapping pixels: the sheet is taller than
    // the test view, and a tap aimed at the label lands on empty space once it is scrolled to
    // the edge. This still exercises the real closure, which is what could regress.
    final hubButton = t.widget<TextButton>(
      find.widgetWithText(TextButton, 'Get foreground model in Models Hub'),
    );
    expect(hubButton.onPressed, isNotNull);
    hubButton.onPressed!();
    await t.pumpAndSettle();
    expect(opened, true);
  });
  testWidgets('render displays measured stages and allows cancellation', (
    t,
  ) async {
    final pending = Completer<dynamic>();
    var cancelled = false;
    mock((c) async {
      if (c.method == 'state') {
        return {
          'source': {'faces': 1},
        };
      }
      if (c.method == 'modelStatus') return {'installed': true};
      if (c.method == 'videoStatus') {
        return {
          'selected': true,
          'progress': {
            'phase': 'rendering',
            'frames': 10,
            'swapped': 9,
            'fraction': .4,
            'elapsedMs': 10000,
            'timingsMs': {
              'detect': 3000,
              'process': 5000,
              'encode': 100,
              'alignment': 500,
              'inference': 4000,
              'composite': 300,
            },
          },
        };
      }
      if (c.method == 'renderVideo') return pending.future;
      if (c.method == 'cancelVideo') {
        cancelled = true;
        // Two steps, because that is what a device does: the request is accepted now, and
        // the render resolves as cancelled when the frame in flight finishes. Completing the
        // render inside this call would model a cancel that arrived too late.
        Future<void>.delayed(
          const Duration(milliseconds: 50),
          () => pending.complete({'cancelled': true}),
        );
        return {'requested': true};
      }
      return null;
    });
    await screen(t);
    await t.tap(find.text('Render V2 video'));
    await t.pump(const Duration(seconds: 1));
    await t.pump();
    expect(
      find.textContaining('10 processed · 9 swapped · 1 unchanged'),
      findsOneWidget,
    );
    await open(t, 'Swap coverage');
    expect(
      find.textContaining('Detection 3.0s · Processing 5.0s'),
      findsOneWidget,
    );
    expect(find.textContaining('Model 4.0s · Blend 0.3s'), findsOneWidget);
    await t.tap(find.text('Cancel'));
    await t.pump();
    expect(cancelled, true);
    // The request is acknowledged first: a cancel stops before the next frame starts and
    // never mid-save. The wording changed with the preemption fix - it used to promise "the
    // end of this frame", which was the bug rather than the contract.
    expect(
      find.textContaining('Cancelling. The frame in progress finishes'),
      findsOneWidget,
    );
    await t.pumpAndSettle();
    expect(find.text('V2 video cancelled.'), findsOneWidget);
  });
  testWidgets('finished output shows private gallery save and timings', (
    t,
  ) async {
    mock((c) async {
      if (c.method == 'state') return {};
      if (c.method == 'videoStatus') {
        return {
          'selected': true,
          'outputReady': true,
          'savedToAppGallery': true,
          'frames': 124,
          'swapped': 120,
          'progress': {'phase': 'finished', 'elapsedMs': 112900},
          'timingsMs': {
            'detect': 53000,
            'process': 47000,
            'inference': 40000,
            'composite': 3000,
          },
        };
      }
      return null;
    });
    await screen(t);
    expect(find.text('Saved to App Gallery.', skipOffstage: false), findsOneWidget);
    // The summary is pinned under the picture now, so it is the same facts in one line.
    expect(
      find.textContaining('124 processed · 120 swapped · 4 unchanged'),
      findsOneWidget,
    );
    expect(find.textContaining('Render time: 112.9s'), findsOneWidget);
    // The stage breakdown lives on the Progress section; walk there the way a user would.
    await open(t, 'Swap coverage');
    expect(find.textContaining('Model 40.0s · Blend 3.0s'), findsOneWidget);
  });
  testWidgets(
    'live preview shows paired progress and stop requests partial save',
    (t) async {
      final pending = Completer<dynamic>();
      var stopRequested = false;
      var frameNumber = 12;
      final png = base64Decode(
        'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=',
      );
      mock((c) async {
        if (c.method == 'state') {
          return {
            'source': {'faces': 1},
          };
        }
        if (c.method == 'modelStatus') return {'installed': true};
        if (c.method == 'videoStatus') {
          return {
            'selected': true,
            'livePreview': {
              'original': png,
              'processed': png,
              'frame': frameNumber,
              'swapped': false,
              'ageMs': 500,
            },
            'progress': {
              'phase': 'rendering',
              'frames': 12,
              'swapped': 9,
              'elapsedMs': 3000,
            },
          };
        }
        if (c.method == 'renderVideo') return pending.future;
        if (c.method == 'stopAndSaveVideo') {
          stopRequested = true;
          return null;
        }
        return null;
      });
      // Default width, not narrow: the test font draws every glyph as a full square, so the
      // live comparison's controls overflow a 320 px test viewport. That is a test artifact,
      // not a layout fault - width is not what this test measures. The pre-30-UI version of
      // this test hid it only because a lazy list never built this widget at that width.
      await screen(t);
      // The footer is at the foot of the column, so it is scrolled to before it is tapped.
      await open(t, 'Render V2 video');
      await t.tap(find.text('Render V2 video'));
      await t.pump(const Duration(seconds: 1));
      await t.pump();
      // Build 114 changed what is asserted here, on purpose.
      //
      // The Compare / Original only / Processed only pills, the Freeze button and the shared
      // pinch-zoom were removed from the live comparison: they were the three stacked rows that
      // overflowed the preview box and painted over the status text, and zoom is explicitly not
      // allowed on either tab. So this test now asserts the opposite of what it used to - both
      // panes are drawn, and there is no zoom surface at all.
      await toTop(t);
      expect(find.text('Original'), findsOneWidget);
      expect(find.text('Processed'), findsOneWidget);
      expect(find.text('Original only'), findsNothing);
      expect(find.text('Compare'), findsNothing);
      expect(find.text('Freeze comparison'), findsNothing);
      expect(find.textContaining('pinch to zoom'), findsNothing);
      // No InteractiveViewer: pinch-zoom and pan must not exist on this tab.
      expect(find.byType(InteractiveViewer), findsNothing);
      expect(find.textContaining('Frame 12 · Unchanged'), findsOneWidget);
      // Freeze is gone, so the caption has to follow the live frames instead of being pinned:
      // a render that keeps going must keep the picture moving. That is the same rule the old
      // frozen-frame assertions protected, checked the other way round.
      frameNumber = 13;
      await t.pump(const Duration(seconds: 1));
      await t.pump();
      expect(find.textContaining('Frame 13 · Unchanged'), findsOneWidget);
      expect(find.textContaining('Frozen frame'), findsNothing);
      expect(find.text('Resume live comparison'), findsNothing);
      // The trim card and the always-visible render clock now sit above the render buttons,
      // so the progress panel's own controls have moved further down the lazy list. ensureVisible
      // alone scrolls them into view but can leave them under the bottom sheet's edge.
      await t.ensureVisible(find.text('Stop & save partial'));
      // Not pumpAndSettle: a render is in progress, so an indeterminate indicator is on
      // screen and "settled" never arrives. Two frames is what a tap needs.
      await t.pump();
      await t.pump(const Duration(milliseconds: 32));
      await t.tap(find.text('Stop & save partial'));
      await t.pump();
      expect(stopRequested, isTrue);
      expect(find.text('Stopping and finalizing…'), findsOneWidget);
      pending.complete({'savedToAppGallery': true, 'partial': true});
      await t.pumpAndSettle();
      await toTop(t);
      expect(
        find.text('Partial V2 video saved to App Gallery.'),
        findsOneWidget,
      );
    },
  );
  testWidgets('private save failure exposes retry', (t) async {
    var saved = false;
    mock((c) async {
      if (c.method == 'state') return {};
      if (c.method == 'videoStatus') {
        return {
          'selected': true,
          'outputReady': true,
          'savedToAppGallery': saved,
        };
      }
      if (c.method == 'saveVideo') {
        saved = true;
        return {'ok': true};
      }
      return null;
    });
    await screen(t);
    // The status strip and the message both state that the save is unconfirmed.
    expect(find.textContaining('Save not confirmed'), findsWidgets);
    await t.tap(find.text('Retry'));
    await t.pumpAndSettle();
    expect(saved, true);
    expect(find.text('Saved to App Gallery.'), findsOneWidget);
  });
  testWidgets('private failure history can reopen and copy a report', (
    t,
  ) async {
    String? copied;
    messenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == 'Clipboard.setData') {
        copied = (call.arguments as Map)['text'] as String;
      }
      return null;
    });
    addTearDown(
      () => messenger.setMockMethodCallHandler(SystemChannels.platform, null),
    );
    mock((c) async {
      if (c.method == 'state') return <String, dynamic>{};
      if (c.method == 'recentFailureReports') {
        return [
          {
            'timestampMs': 1700000000000,
            'report': {
              'kind': 'video',
              'v2Report': {
                'Status': 'Cancelled and discarded; counters are partial',
                'Frames processed': 123,
                'Frames swapped': 100,
              },
            },
          },
        ];
      }
      return null;
    });
    await screen(t);
    await t.tap(find.byTooltip('Recent V2 failure reports'));
    await t.pumpAndSettle();
    expect(find.text('Recent V2 failure reports'), findsOneWidget);
    await t.tap(find.text('Cancelled and discarded; counters are partial'));
    await t.pumpAndSettle();
    expect(find.text('V2 Render Report'), findsOneWidget);
    await t.tap(find.text('Copy Details'));
    await t.pump();
    expect(copied, contains('Frames processed: 123'));
    expect(copied, isNot(contains('content://')));
  });
  testWidgets('clearing history is confirmed and does not address gallery', (
    t,
  ) async {
    var cleared = false;
    mock((c) async {
      if (c.method == 'state') return <String, dynamic>{};
      if (c.method == 'recentFailureReports') {
        return [
          {
            'timestampMs': 1,
            'report': {
              'kind': 'video',
              'v2Report': {
                'Status': 'Failed: stage unknown; counters are partial',
              },
            },
          },
        ];
      }
      if (c.method == 'clearFailureReports') {
        cleared = true;
        return null;
      }
      return null;
    });
    await screen(t);
    await t.tap(find.byTooltip('Recent V2 failure reports'));
    await t.pumpAndSettle();
    await t.tap(find.text('Clear'));
    await t.pumpAndSettle();
    expect(cleared, false);
    expect(find.textContaining('not gallery videos'), findsOneWidget);
    await t.tap(find.text('Clear').last);
    await t.pumpAndSettle();
    expect(cleared, true);
    expect(find.text('No saved failure reports.'), findsOneWidget);
  });
  testWidgets('unreadable history can be cleared only after confirmation', (
    t,
  ) async {
    var cleared = false;
    mock((c) async {
      if (c.method == 'state') return <String, dynamic>{};
      if (c.method == 'recentFailureReports') {
        throw PlatformException(code: 'REPORT_HISTORY');
      }
      if (c.method == 'clearFailureReports') {
        cleared = true;
        return null;
      }
      return null;
    });
    await screen(t);
    await t.tap(find.byTooltip('Recent V2 failure reports'));
    await t.pumpAndSettle();
    expect(find.textContaining('Could not read history.'), findsOneWidget);
    await t.tap(find.text('Clear'));
    await t.pumpAndSettle();
    expect(cleared, false);
    await t.tap(find.text('Clear').last);
    await t.pumpAndSettle();
    expect(cleared, true);
    expect(find.text('No saved failure reports.'), findsOneWidget);
  });
  testWidgets(
    'settings sheet no longer duplicates the Models Hub entry point',
    (t) async {
      mock((c) async => c.method == 'state' ? <String, dynamic>{} : null);
      await screen(t);
      await t.tap(find.byTooltip('V2 settings'));
      await t.pumpAndSettle();
      // Model management moved out of this sheet on request; it lives in Models Hub, and the
      // hub is reachable from the tab header. Nothing here should still point at it.
      expect(find.text('Models'), findsNothing);
      expect(find.text('Manage V2 models in Models Hub'), findsNothing);
      expect(
        find.textContaining('notifications do not guarantee background completion'),
        findsNothing,
      );
      // The switches themselves must still be there.
      await t.scrollUntilVisible(
        find.text('Model CPU threads'),
        200,
        scrollable: find
            .descendant(
              of: find.byType(ListView).last,
              matching: find.byType(Scrollable),
            )
            .first,
      );
      expect(find.text('Model CPU threads'), findsOneWidget);
    },
  );
  testWidgets('batch source picker adds selected photos and reports failures', (
    t,
  ) async {
    mock((c) async {
      if (c.method == 'state') return <String, dynamic>{};
      if (c.method == 'pickSources') {
        return {
          'cancelled': false,
          'added': 2,
          'failed': 1,
          'state': {
            'source': {'faces': 1},
            'source2': {'faces': 1},
          },
        };
      }
      return null;
    });
    await screen(t);
    await t.tap(find.text('Source'));
    await t.pumpAndSettle();
    await t.tap(find.text('Add multiple photos'));
    await t.pumpAndSettle();
    expect(inSheet('Photo 1'), findsOneWidget);
    expect(inSheet('Photo 2'), findsOneWidget);
    expect(inSheet('Photo 3'), findsOneWidget);
    await t.binding.handlePopRoute();
    await t.pumpAndSettle();
    expect(
      find.textContaining('2 source photos added; 1 could not be used'),
      findsOneWidget,
    );
  });

  testWidgets('render clock updates with zero frames and stops after render', (
    t,
  ) async {
    final pending = Completer<dynamic>();
    int elapsed = 2000;
    bool finished = false;
    mock((c) async {
      if (c.method == 'state') {
        return {
          'source': {'faces': 1},
        };
      }
      if (c.method == 'modelStatus') return {'installed': true};
      if (c.method == 'videoStatus') {
        return {
          'selected': true,
          'progress': {
            'phase': finished ? 'finished' : 'rendering',
            'frames': 0,
            'swapped': 0,
            'elapsedMs': elapsed,
          },
        };
      }
      if (c.method == 'renderVideo') return pending.future;
      return null;
    });
    await screen(t);
    await t.tap(find.text('Render V2 video'));
    await t.pump(const Duration(seconds: 1));
    await t.pump();
    expect(find.text('Render time: 2.0s (running)'), findsOneWidget);
    elapsed = 6000;
    await t.pump(const Duration(seconds: 1));
    await t.pump();
    expect(find.text('Render time: 6.0s (running)'), findsOneWidget);
    finished = true;
    pending.complete({'savedToAppGallery': true});
    await t.pumpAndSettle();
    expect(find.text('Render time: 6.0s (stopped)'), findsOneWidget);
  });

  testWidgets(
    'cancel remains available during gallery save and warns about uncertainty',
    (t) async {
      final pending = Completer<dynamic>();
      var requested = false;
      mock((c) async {
        if (c.method == 'state') {
          return {
            'source': {'faces': 1},
          };
        }
        if (c.method == 'modelStatus') return {'installed': true};
        if (c.method == 'videoStatus') {
          return {
            'selected': true,
            'progress': {
              'phase': 'saving',
              'frames': 10,
              'swapped': 9,
              'elapsedMs': 10000,
            },
          };
        }
        if (c.method == 'renderVideo') return pending.future;
        if (c.method == 'cancelVideo') {
          requested = true;
          return {'requested': true, 'saveUncertain': true};
        }
        return null;
      });
      await screen(t);
      await t.tap(find.text('Render V2 video'));
      await t.pump(const Duration(seconds: 1));
      await t.pump();
      // A job that is running and has never saved reads "(running)"; the pinned strip says so
      // rather than showing a stopped clock beside a live render.
      expect(find.textContaining('Render time:'), findsOneWidget);
      await t.tap(find.text('Cancel'));
      await t.pump();
      expect(requested, true);
      // A cancel during a save cannot be confirmed either way, and the screen says so.
      expect(
        find.textContaining('Check App Gallery'),
        findsWidgets,
      );
      pending.complete({'cancelled': true, 'saveUncertain': true});
      await t.pumpAndSettle();
      expect(find.textContaining('Check App Gallery'), findsWidgets);
    },
  );

  testWidgets(
    'detector switches and wider mouth experiment pass explicit settings',
    (t) async {
      Map? args;
      mock((c) async {
        if (c.method == 'state') {
          return {
            'source': {'faces': 1},
          };
        }
        if (c.method == 'modelStatus') return {'installed': true};
        if (c.method == 'videoStatus') return {'selected': true};
        if (c.method == 'renderVideo') {
          args = c.arguments as Map;
          return {'savedToAppGallery': true};
        }
        return null;
      });
      await screen(t);
      await t.tap(find.byTooltip('V2 settings'));
      await t.pumpAndSettle();
      // The "Try faster" quick-set button is gone: fast detection is the default profile now,
      // so the individual switches are the only way to set it, and that is what is exercised.
      expect(find.text('Try faster'), findsNothing);
      Future<void> scrollTo(String label) async {
        await t.scrollUntilVisible(
          find.text(label),
          200,
          scrollable: find
              .descendant(
                of: find.byType(ListView).last,
                matching: find.byType(Scrollable),
              )
              .first,
        );
        await t.pumpAndSettle();
      }
      // scrollUntilVisible only travels one way, so these must be visited in the sheet's
      // own order, top to bottom.
      await scrollTo('Live side-by-side preview');
      await t.tap(find.text('Live side-by-side preview'));
      await t.pumpAndSettle();
      // Both are on by default now; tapping would switch them off and the assertion below would
      // fail with no product change. Check the default instead, then leave them alone.
      for (final label in const ['Fast face detection', 'Smaller detector input']) {
        await scrollTo(label);
        final tile = t.widget<SwitchListTile>(
          find.ancestor(of: find.text(label), matching: find.byType(SwitchListTile)),
        );
        expect(tile.value, isTrue, reason: '$label ships on by default');
      }
      await scrollTo('Keep target mouth');
      await t.tap(find.text('Keep target mouth'));
      await t.pumpAndSettle();
      await scrollTo('Wider target mouth area');
      await t.tap(find.text('Wider target mouth area'));
      await t.pumpAndSettle();
      await t.binding.handlePopRoute();
      await t.pumpAndSettle();
      await t.tap(find.text('Render V2 video'));
      await t.pumpAndSettle();
      expect(args?['fastDetector'], true);
      expect(args?['smallDetectorInput'], true);
      expect(args?['livePreview'], false);
      expect(args?['preserveTargetMouth'], true);
      expect(args?['wideTargetMouth'], true);
    },
  );
  testWidgets(
    'photo mode is on the main workspace and uses four model threads',
    (t) async {
      final calls = <String>[];
      Map? renderArgs;
      final png = base64Decode(
        'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=',
      );
      mock((c) async {
        calls.add(c.method);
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
      await screen(t, narrow: true);
      expect(find.text('Photo'), findsOneWidget);
      await t.tap(find.text('Photo'));
      await t.pumpAndSettle();
      expect(find.text('Target photo'), findsOneWidget);
      // In the single column the save and render actions are both below the preview, so the
      // render button is scrolled to first and the view is brought back afterwards.
      await open(t, 'Render V2 photo');
      await t.tap(find.text('Render V2 photo'));
      await t.pumpAndSettle();
      expect(renderArgs?['modelThreads'], 4);
      // In the single column the save action sits in the photo render section and the render
      // footer is below it. That means it does NOT need scrolling to reach - but in this test the
      // render tap has already moved the viewport, and the widget is lazily unmounted when it
      // leaves. Wait for it and scroll it back into view without passing it.
      final saveLabel = find.text('Save full-resolution photo to phone gallery');
      if (saveLabel.evaluate().isEmpty) {
        await t.drag(find.byType(Scrollable).first, const Offset(0, 400));
        await t.pumpAndSettle();
      }
      await t.ensureVisible(saveLabel);
      await t.pumpAndSettle();
      await t.tap(saveLabel);
      await t.pumpAndSettle();
      expect(calls, contains('savePhoto'));
      expect(t.takeException(), isNull);
    },
  );

  testWidgets('photo stage inspector is explicit and shows matched stages', (
    t,
  ) async {
    var requests = 0;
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
      if (c.method == 'inspectPhotoStages') {
        requests++;
        return {
          for (final key in [
            'original',
            'aligned',
            'model',
            'rawMask',
            'alpha',
            'composite',
          ])
            key: Uint8List.fromList(png),
        };
      }
      return null;
    });
    await screen(t);
    expect(requests, 0);
    await t.tap(find.text('Photo'));
    await t.pumpAndSettle();
    await t.ensureVisible(find.text('Inspect photo stages'));
    await t.pumpAndSettle();
    await t.tap(find.text('Inspect photo stages'));
    await t.pump();
    await t.pump(const Duration(milliseconds: 500));
    expect(requests, 1);
    expect(find.text('Photo stage inspector'), findsOneWidget);
    expect(find.text('Aligned target crop'), findsOneWidget);
    expect(
      find.text('Model output (already mixed with target)'),
      findsOneWidget,
    );
    expect(find.text('Processed blend alpha'), findsOneWidget);
    await t.tap(find.text('Close'));
    await t.pumpAndSettle();
    expect(find.text('Photo stage inspector'), findsNothing);
  });
  testWidgets('closing the inspector never leaves the tab greyed out', (t) async {
    // Reported from a device: after opening and closing the stage inspector once, every
    // render/save button stayed disabled until the app was killed. `_busyRole` gates all of
    // them, and it used to be cleared in a finally that only ran after the dialog closed.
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
      if (c.method == 'inspectPhotoStages') {
        return {
          for (final key in [
            'original',
            'aligned',
            'model',
            'rawMask',
            'alpha',
            'composite',
          ])
            key: Uint8List.fromList(png),
        };
      }
      return null;
    });
    await screen(t);
    await t.tap(find.text('Photo'));
    await t.pumpAndSettle();

    FilledButton renderButton() => t.widget<FilledButton>(
      find.widgetWithText(FilledButton, 'Render V2 photo'),
    );

    expect(renderButton().onPressed, isNotNull);
    await t.ensureVisible(find.text('Inspect photo stages'));
    await t.pumpAndSettle();
    await t.tap(find.text('Inspect photo stages'));
    await t.pump();
    await t.pump(const Duration(milliseconds: 500));
    expect(find.text('Photo stage inspector'), findsOneWidget);
    await t.tap(find.text('Close'));
    await t.pumpAndSettle();
    expect(find.text('Photo stage inspector'), findsNothing);

    // The whole point: the workspace is usable again without restarting.
    expect(renderButton().onPressed, isNotNull);
    // Only one spinner source exists and it is hidden whenever the tab is idle.
    expect(find.byType(LinearProgressIndicator), findsNothing);
  });
}
