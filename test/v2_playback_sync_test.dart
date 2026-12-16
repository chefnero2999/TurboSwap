import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/widgets/v2_playback_sync.dart';

void main() {
  test('staggered matching progress does not trigger a seek', () {
    final sync = V2PlaybackSync();
    expect(sync.observe('before', 1000, true, 1000), isNull);
    expect(sync.observe('after', 1120, true, 1120), isNull);
    expect(sync.observe('before', 1240, true, 1240), isNull);
  });
  test('real drift triggers correction then requires two fresh samples and cooldown', () {
    final sync = V2PlaybackSync();
    expect(sync.observe('before', 1000, true, 1000), isNull);
    expect(sync.observe('after', 800, true, 1100), 1100);
    expect(sync.observe('after', 900, true, 1150), isNull);
    expect(sync.observe('before', 1200, true, 1200), isNull);
    expect(
      sync.observe('before', 1700, true, 1700),
      isNull,
    ); // other sample stale
    expect(sync.observe('after', 1300, true, 1710), 1710);
  });
  test(
    'paused, stale, backwards clock, and reset cannot trigger correction',
    () {
      final sync = V2PlaybackSync();
      expect(sync.observe('before', 1000, false, 1000), isNull);
      expect(sync.observe('after', 100, true, 1010), isNull);
      sync.reset();
      expect(sync.observe('before', 1000, true, 1000), isNull);
      expect(sync.observe('after', 100, true, 1400), isNull);
      expect(sync.observe('after', 100, true, 900), isNull);
      sync.reset();
      expect(sync.observe('after', 100, true, 2000), isNull);
    },
  );
  test('invalid samples are rejected', () {
    final sync = V2PlaybackSync();
    expect(() => sync.observe('other', 0, true, 0), throwsArgumentError);
    expect(() => sync.observe('before', -1, true, 0), throwsArgumentError);
    expect(() => sync.observe('before', 0, true, -1), throwsArgumentError);
  });
}
