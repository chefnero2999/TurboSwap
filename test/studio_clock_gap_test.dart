import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/screens/studio_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';

/// The studio shows an engine time and a wall time. They were never the same measurement,
/// and reading one as the other is what produced the "1.5-3 s became 8-13 s" conclusion.
/// These tests pin the gap line so it keeps naming the phases that sit outside the engine
/// clock instead of quietly turning into a second contradictory number.
void main() {
  SwapTelemetry tel({
    double swap = 1200,
    double mask = 150,
    double blend = 200,
    double encode = 100,
  }) =>
      SwapTelemetry(
        mlKitMs: 0,
        arcFaceMs: 0,
        swapMs: swap,
        maskMs: mask,
        restoreMs: 0,
        blendMs: blend,
        encodeMs: encode,
        totalMs: swap + mask + blend + encode,
        usedGpu: false,
        swapperId: 'hififace',
        executionMode: 'ORT/CPU',
      );

  test('a small gap is treated as noise and prints nothing', () {
    // 1650 ms of engine work, 1800 ms of wall time: 150 ms outside, mostly channel + copy.
    expect(StudioScreenState.clockGapLine(tel(), 1800), isNull);
  });

  test('a large gap is reported with the outside phases named', () {
    final line = StudioScreenState.clockGapLine(tel(), 11000);

    expect(line, isNotNull);
    expect(line, contains('Wall 11.00s'));
    expect(line, contains('engine phases 1.65s'));
    expect(line, contains('outside them 9.35s'));
    // The point of the line: say what the extra time actually is.
    expect(line, contains('ML Kit detection'));
    expect(line, contains('save/encode'));
  });

  test('engine phases are shown as a share of wall so a slow total is not read as slow models', () {
    final line = StudioScreenState.clockGapLine(tel(), 11000)!;
    expect(line, contains('(15%)'));
  });

  test('no wall measurement means no line rather than a guessed one', () {
    expect(StudioScreenState.clockGapLine(tel(), null), isNull);
    expect(StudioScreenState.clockGapLine(tel(), 0), isNull);
  });
}
