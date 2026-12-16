/// Estimates drift using time-stamped progress samples from independent players.
/// This only reduces unnecessary corrections; Android playback is not frame-accurate.
class V2PlaybackSync {
  static const int maxAgeMs = 300;
  static const int correctionCooldownMs = 500;
  static const int toleranceMs = 120;
  final Map<String, _Sample> _samples = {};
  int? _lastCorrectionMs;

  void reset() {
    _samples.clear();
    _lastCorrectionMs = null;
  }

  /// Returns an estimated master position to seek the follower to, or null.
  /// Samples must both be playing, recent, and taken after the previous seek.
  int? observe(String role, int positionMs, bool playing, int nowMs) {
    if ((role != 'before' && role != 'after') || positionMs < 0 || nowMs < 0) {
      throw ArgumentError('Invalid playback sample');
    }
    _samples[role] = _Sample(positionMs, playing, nowMs);
    final before = _samples['before'];
    final after = _samples['after'];
    if (before == null || after == null || !before.playing || !after.playing) {
      return null;
    }
    final beforeAge = nowMs - before.timeMs;
    final afterAge = nowMs - after.timeMs;
    if (beforeAge < 0 ||
        afterAge < 0 ||
        beforeAge > maxAgeMs ||
        afterAge > maxAgeMs) {
      return null;
    }
    final last = _lastCorrectionMs;
    if (last != null && (nowMs < last || nowMs - last < correctionCooldownMs)) {
      return null;
    }
    // Progress notifications are asynchronous. Compare positions projected to the
    // same instant, not a new event against the other player's old position.
    final estimatedBefore = before.positionMs + beforeAge;
    final estimatedAfter = after.positionMs + afterAge;
    if ((estimatedBefore - estimatedAfter).abs() <= toleranceMs) return null;
    _lastCorrectionMs = nowMs;
    _samples.clear(); // Require fresh samples from both after a correction.
    return estimatedBefore;
  }
}

class _Sample {
  final int positionMs;
  final bool playing;
  final int timeMs;
  const _Sample(this.positionMs, this.playing, this.timeMs);
}
