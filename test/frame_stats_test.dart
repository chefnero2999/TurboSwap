import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/models/frame_stats.dart';

/// The Video tab used to show an average of 240 with a minimum of 260.
///
/// That was not a rounding artefact: `avg` came from the engine (elapsed ÷ processed) while
/// min/max were accumulated separately in Flutter from progress events. Two populations,
/// no ordering guarantee, and the panel contradicted itself. These tests hold the one
/// invariant that makes the numbers readable: min <= avg <= max, always.
void main() {
  test('min, avg and max never contradict each other', () {
    final s = FrameStats()
      ..add(120)
      ..add(140)
      ..add(300); // one throttled frame

    expect(s.isConsistent, isTrue);
    expect(s.min <= s.avg, isTrue);
    expect(s.avg <= s.max, isTrue);
  });

  test('a slow engine average is clamped into the measured range', () {
    // The exact reported symptom: engine says 240 ms, frames actually measured 260..400.
    final s = FrameStats();
    for (final v in [260.0, 300.0, 380.0, 400.0, 280.0, 320.0, 360.0, 340.0]) {
      s.add(v);
    }
    s.avgWall = 240.0;

    expect(s.avgWall < s.min, isTrue, reason: 'precondition: raw avg is below the range');
    // The displayed average must not sit below the fastest frame.
    expect(s.avgDisplayed >= s.min, isTrue);
    expect(s.avgDisplayed <= s.max, isTrue);
    expect(s.isConsistent, isTrue);
  });

  test('one huge outlier does not move the trimmed range', () {
    final s = FrameStats();
    for (var i = 0; i < 20; i++) {
      s.add(100.0 + i);
    }
    s.add(9000.0); // a keyframe, a GC pause, or the phone being picked up

    // 21 samples: one is trimmed from each end, so the visible max is the second largest.
    expect(s.max, 119.0);
    expect(s.min, 101.0);
    // The median is unmoved by the outlier; the mean is not, which is why median is shown.
    expect(s.median, closeTo(110.0, 0.5));
    expect(s.avg > s.median, isTrue);
  });

  test('fewer than eight samples keeps the raw extremes', () {
    final s = FrameStats()
      ..add(50)
      ..add(50)
      ..add(500);

    // Trimming a third of a three-frame sample would hide the spike entirely.
    expect(s.max, 500.0);
    expect(s.min, 50.0);
  });

  test('zero and negative frames are refused rather than dragging the minimum to zero', () {
    final s = FrameStats()
      ..add(200)
      ..add(0)
      ..add(-5);

    expect(s.count, 1);
    expect(s.min, 200.0);
    expect(s.isConsistent, isTrue);
  });

  test('an empty summary reports zero instead of NaN', () {
    final s = FrameStats();

    expect(s.hasSamples, isFalse);
    expect(s.avg, 0);
    expect(s.min, 0);
    expect(s.max, 0);
    expect(s.median, 0);
    expect(s.isConsistent, isTrue);
  });

  test('the sample list is bounded, so a long render cannot grow without limit', () {
    final s = FrameStats();
    for (var i = 1; i <= 6000; i++) {
      s.add(i.toDouble());
    }

    expect(s.count <= 4000, isTrue);
    // Halving must not corrupt the ordering guarantee.
    expect(s.isConsistent, isTrue);
  });

  test('a disagreement between engine clock and measured mean is surfaced, not hidden', () {
    final s = FrameStats();
    for (var i = 0; i < 10; i++) {
      s.add(100.0);
    }
    s.avgWall = 160.0;

    expect(s.clocksDisagree, isTrue);
    s.avgWall = 105.0;
    expect(s.clocksDisagree, isFalse);
  });
}
