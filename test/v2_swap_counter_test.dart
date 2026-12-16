import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/screens/v2_swap_screen.dart';

/// After build 111a the owner reported: "it's rendering the target video on target video instead
/// of source image over target video" - and the strip had said `434 processed · 2 swapped · 432
/// unchanged`, which cannot distinguish a detection fault from a compositing one.
///
/// These tests pin the sentence that distinguishes them. They are pure: no render, no device, no
/// model file, which is why the formatter is a static function and not a widget.
void main() {
  group('the swap counter says why frames were not swapped', () {
    test('nothing is added while every frame swapped', () {
      final line = V2SwapCounter.reasonLine(434, 434, const {
        'unchanged_NO_FACE': 0,
      });
      expect(line, isEmpty);
    });

    test('no counts yet produces no sentence', () {
      // Early in a render detectorCounts may be absent. Guessing here would print "no face 0",
      // which teaches the eye to ignore the line.
      expect(V2SwapCounter.reasonLine(10, 0, null), isEmpty);
      expect(V2SwapCounter.reasonLine(10, 0, const <String, int>{}), isEmpty);
      expect(V2SwapCounter.reasonLine(0, 0, const {'unchanged_NO_FACE': 5}), isEmpty);
    });

    test('no face in every frame is named as a detection fault', () {
      // This is the case that looks exactly like the owner's report: the swap never ran.
      final line = V2SwapCounter.reasonLine(434, 2, const {
        'unchanged_NO_FACE': 432,
      });
      expect(line, contains('why:'));
      expect(line, contains('no face 432'));
      expect(line, isNot(contains('blend')));
    });

    test('a found face with an empty blend is named as a compositing fault', () {
      // The opposite conclusion from the same "432 unchanged" headline: detection worked and
      // the blend produced nothing, so the fault is downstream of the face.
      final line = V2SwapCounter.reasonLine(434, 2, const {
        'unchanged_COMPOSITE_EMPTY': 430,
        'unchanged_COMPOSITE_UNCHANGED': 2,
      });
      expect(line, contains('blend empty 430'));
      expect(line, contains('blend changed nothing 2'));
      expect(line, isNot(contains('no face')));
    });

    test('a mixed render names every reason that actually occurred', () {
      final line = V2SwapCounter.reasonLine(434, 100, const {
        'unchanged_NO_FACE': 300,
        'unchanged_COMPOSITE_EMPTY': 34,
        'unchanged_COMPOSITE_UNCHANGED': 0,
        'unchanged_UNKNOWN': 0,
      });
      expect(line, contains('no face 300'));
      expect(line, contains('blend empty 34'));
      expect(line, isNot(contains('reason not recorded')));
      // Reasons are ordered detection-first, because that is the order they are worth acting on.
      expect(line.indexOf('no face'), lessThan(line.indexOf('blend empty')));
    });

    test('a frame with no recorded reason is admitted, not hidden', () {
      final line = V2SwapCounter.reasonLine(10, 8, const {'unchanged_UNKNOWN': 2});
      expect(line, contains('reason not recorded 2'));
    });

    test('the sentence sits on its own line under the counts', () {
      final line = V2SwapCounter.reasonLine(10, 2, const {'unchanged_NO_FACE': 8});
      expect(line.startsWith('\n'), isTrue);
    });
  });
}
