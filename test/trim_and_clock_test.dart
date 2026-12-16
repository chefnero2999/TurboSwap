import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:turboswap/widgets/render_clock_bar.dart';
import 'package:turboswap/widgets/trim_bar.dart';

/// The complaint was that no single place said how long a render takes. These pin the three
/// states that place has to cover — before, during and after — and that the trim control
/// reports times a person can read rather than slider fractions.
void main() {
  Future<void> pump(WidgetTester t, Widget child) async {
    await t.pumpWidget(MaterialApp(home: Scaffold(body: Column(children: [child]))));
    await t.pump();
  }

  group('render clock', () {
    testWidgets('before a job it says so instead of showing a fake zero', (t) async {
      await pump(
        t,
        const RenderClockBar(running: false, finished: false, elapsed: Duration.zero),
      );
      expect(find.text('Not started'), findsOneWidget);
    });

    testWidgets('during a job it shows elapsed and what is left', (t) async {
      await pump(
        t,
        const RenderClockBar(
          running: true,
          finished: false,
          elapsed: Duration(seconds: 12),
          estimate: Duration(seconds: 30),
          framesDone: 40,
          framesTotal: 100,
        ),
      );
      expect(find.textContaining('Running · 12.0s of about 30.0s'), findsOneWidget);
      expect(find.textContaining('40 / 100'), findsOneWidget);
      expect(find.textContaining('18.0s'), findsOneWidget); // remaining
    });

    testWidgets('after a job it keeps the real wall time on screen', (t) async {
      await pump(
        t,
        const RenderClockBar(
          running: false,
          finished: true,
          elapsed: Duration(seconds: 47),
          estimate: Duration(seconds: 50),
        ),
      );
      // The finished figure and the estimate both stay visible, so a bad estimate is
      // visible rather than quietly dropped the moment the job ends.
      expect(find.textContaining('Finished in 47.0s'), findsOneWidget);
      expect(find.textContaining('estimated 50.0s'), findsOneWidget);
    });

    testWidgets('a stopped job says why rather than looking completed', (t) async {
      await pump(
        t,
        const RenderClockBar(
          running: false,
          finished: true,
          elapsed: Duration(seconds: 20),
          endedBecause: 'stopped and saved part',
        ),
      );
      expect(find.textContaining('stopped and saved part'), findsOneWidget);
    });

    testWidgets('there is no estimate until enough frames have been measured', (t) async {
      await pump(
        t,
        const RenderClockBar(
          running: true,
          finished: false,
          elapsed: Duration(seconds: 1),
          framesDone: 2,
          framesTotal: 900,
        ),
      );
      // An estimate extrapolated from two frames would be noise printed as a promise.
      expect(find.textContaining('of about'), findsNothing);
    });

    testWidgets('a long render is formatted as clock time, not thousands of seconds',
        (t) async {
      await pump(
        t,
        const RenderClockBar(
          running: false,
          finished: true,
          elapsed: Duration(minutes: 4, seconds: 5),
        ),
      );
      expect(find.textContaining('Finished in 04:05'), findsOneWidget);
    });
  });

  group('trim bar', () {
    testWidgets('the whole clip is the default and says so', (t) async {
      await pump(
        t,
        TrimBar(
          durationMs: 120000,
          startMs: 0,
          endMs: 120000,
          onChanged: (_) {},
        ),
      );
      expect(find.textContaining('Whole clip'), findsWidgets);
      expect(find.textContaining('02:00'), findsWidgets);
    });

    testWidgets('a selection reports start, end and length as time', (t) async {
      await pump(
        t,
        TrimBar(
          durationMs: 120000,
          startMs: 15000,
          endMs: 45000,
          onChanged: (_) {},
        ),
      );
      expect(find.textContaining('00:15'), findsWidgets);
      expect(find.textContaining('00:45'), findsWidgets);
      expect(find.textContaining('00:30 of 02:00'), findsOneWidget);
    });

    testWidgets('the steppers move the window by a fixed step and stay in bounds',
        (t) async {
      int? start;
      int? end;
      await pump(
        t,
        TrimBar(
          durationMs: 60000,
          startMs: 10000,
          endMs: 30000,
          onChanged: (v) {
            start = v.start;
            end = v.end;
          },
        ),
      );
      await t.tap(find.byTooltip('Start later'));
      await t.pump();
      expect(start, 11000);

      await t.tap(find.byTooltip('End earlier'));
      await t.pump();
      expect(end, 29000);
    });

    testWidgets('a disabled control does not emit changes', (t) async {
      var changed = false;
      await pump(
        t,
        TrimBar(
          durationMs: 60000,
          startMs: 0,
          endMs: 60000,
          enabled: false,
          onChanged: (_) => changed = true,
        ),
      );
      await t.tap(find.byTooltip('Start later'));
      await t.pump();
      expect(changed, isFalse);
    });

    testWidgets('clock formatting switches to hours only when it must', (t) async {
      expect(TrimBar.clock(0), '00:00');
      expect(TrimBar.clock(65000), '01:05');
      // Under an hour the minute field is padded, so the width does not jump as it counts.
      expect(TrimBar.clock(3665000), '1:01:05');
    });
  });
}
