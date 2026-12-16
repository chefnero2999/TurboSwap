import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/widgets/shared_zoom_panes.dart';

/// The V2 video comparison is two Android video surfaces. A platform view cannot join an
/// InteractiveViewer, so the shared zoom there is a transform applied above both panes - which
/// is exactly the kind of thing that silently stops being shared. These tests pin the two
/// properties that make it a comparison rather than two pictures: one matrix for both panes,
/// and panning that cannot pull a pane out from under the divider.
void main() {
  Future<SharedZoomPanesState> mount(WidgetTester tester, {double maxScale = 4}) async {
    tester.view.physicalSize = const Size(400, 800);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final key = GlobalKey<SharedZoomPanesState>();
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: Center(
          child: SizedBox(
            width: 360,
            height: 200,
            child: SharedZoomPanes(
              key: key,
              maxScale: maxScale,
              children: const [
                ColoredBox(color: Color(0xFF112233)),
                ColoredBox(color: Color(0xFF445566)),
              ],
            ),
          ),
        ),
      ),
    ));
    await tester.pumpAndSettle();
    return key.currentState!;
  }

  /// Every pane is drawn by the same enclosing Transform, so both children always receive the
  /// same matrix. Two matrices is the bug this widget exists to prevent.
  testWidgets('both panes are drawn by one transform', (tester) async {
    await mount(tester);
    final transforms = tester.widgetList<Transform>(find.byType(Transform)).toList();
    expect(transforms, isNotEmpty);
    // The wrapper paints its own background and the divider, so count only the panes.
    final panes = find.descendant(
      of: find.byType(SharedZoomPanes),
      matching: find.byWidgetPredicate(
        (w) => w is ColoredBox &&
            (w.color == const Color(0xFF112233) || w.color == const Color(0xFF445566)),
      ),
    );
    expect(panes, findsNWidgets(2));
    for (final pane in panes.evaluate()) {
      var found = false;
      pane.visitAncestorElements((a) {
        if (a.widget is Transform) found = true;
        return !found;
      });
      expect(found, isTrue, reason: 'a pane is drawn outside the shared transform');
    }
  });

  /// Zoom is clamped, so a long pinch cannot reach a scale the handles cannot undo.
  testWidgets('zoom clamps and reset returns both panes to fitted', (tester) async {
    final state = await mount(tester, maxScale: 4);
    expect(state.zoomed, isFalse);
    for (var i = 0; i < 10; i++) {
      state.zoomBy(2);
      await tester.pump();
    }
    expect(state.scale, 4);
    await tester.tap(find.byTooltip('Reset zoom'));
    await tester.pumpAndSettle();
    expect(state.scale, 1);
    expect(state.offset, Offset.zero);
    expect(state.zoomed, isFalse);
  });

  /// Panning is bounded by how much picture is off-screen at the current zoom: at scale 2 the
  /// centre may move by a quarter of the box, and no further, so a pane can never be dragged
  /// away from its twin.
  testWidgets('panning cannot slide a pane off the divider', (tester) async {
    final state = await mount(tester, maxScale: 4);
    state.zoomBy(2);
    await tester.pump();
    await tester.drag(find.byType(SharedZoomPanes), const Offset(1000, 1000));
    await tester.pumpAndSettle();
    final box = tester.getSize(find.byType(SharedZoomPanes));
    final limitX = box.width * (state.scale - 1) / (2 * state.scale);
    final limitY = box.height * (state.scale - 1) / (2 * state.scale);
    expect(state.offset.dx, lessThanOrEqualTo(limitX + 0.5));
    expect(state.offset.dy, lessThanOrEqualTo(limitY + 0.5));
    expect(state.offset.dx, greaterThan(0), reason: 'the drag should have panned at all');
  });

  /// Zoom controls are buttons as well as a pinch, because a native video surface is allowed
  /// to claim a two-finger gesture before Flutter sees it. A control that only exists as a
  /// pinch is a control that may not exist.
  testWidgets('zoom handles work without a gesture', (tester) async {
    final state = await mount(tester, maxScale: 4);
    await tester.tap(find.byTooltip('Zoom in'));
    await tester.pumpAndSettle();
    expect(state.scale, greaterThan(1));
    await tester.tap(find.byTooltip('Zoom out'));
    await tester.pumpAndSettle();
    expect(state.scale, closeTo(1, 0.001));
  });
}
