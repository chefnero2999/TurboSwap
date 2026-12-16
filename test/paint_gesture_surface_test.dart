import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:turboswap/widgets/paint_gesture_surface.dart';

void main() {
  testWidgets(
    'painting owns vertical and horizontal drags; review scrolls normally',
    (tester) async {
      tester.view.physicalSize = const Size(400, 700);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      final page = PageController();
      final scroll = ScrollController();
      var enabled = true;
      var starts = 0, moves = 0, ends = 0;
      late StateSetter update;
      await tester.pumpWidget(
        MaterialApp(
          home: StatefulBuilder(
            builder: (context, setState) {
              update = setState;
              return PageView(
                controller: page,
                children: [
                  ListView(
                    controller: scroll,
                    children: [
                      const SizedBox(height: 100),
                      PaintGestureSurface(
                        key: const ValueKey('paint'),
                        enabled: enabled,
                        onStart: (_) => starts++,
                        onMove: (_) => moves++,
                        onEnd: () => ends++,
                        child: const SizedBox(
                          height: 250,
                          child: ColoredBox(color: Colors.blue),
                        ),
                      ),
                      const SizedBox(height: 1200),
                    ],
                  ),
                  const Text('Another tab'),
                ],
              );
            },
          ),
        ),
      );
      for (final delta in [const Offset(0, -120), const Offset(-120, 0)]) {
        final gesture = await tester.startGesture(
          tester.getCenter(find.byKey(const ValueKey('paint'))),
        );
        await gesture.moveBy(delta);
        await gesture.up();
        await tester.pumpAndSettle();
        expect(scroll.offset, 0);
        expect(page.page, 0);
      }
      expect(starts, 2);
      expect(moves, greaterThanOrEqualTo(2));
      expect(ends, 2);
      final gesture = await tester.startGesture(
        tester.getCenter(find.byKey(const ValueKey('paint'))),
      );
      await gesture.cancel();
      await tester.pump();
      expect(ends, 3);
      update(() => enabled = false);
      await tester.pump();
      await tester.drag(
        find.byKey(const ValueKey('paint')),
        const Offset(0, -120),
      );
      await tester.pumpAndSettle();
      expect(scroll.offset, greaterThan(0));
      expect(starts, 3);
      await tester.pumpWidget(const SizedBox.shrink());
      page.dispose();
      scroll.dispose();
    },
  );
}
