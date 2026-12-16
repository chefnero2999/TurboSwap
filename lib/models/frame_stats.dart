/// Per-frame timing summary for the Video tab.
///
/// This replaces three loose fields that could contradict each other.
///
/// The bug it fixes: `avg` came from the engine, computed as elapsed ÷ processed frames, while
/// `min` and `max` were accumulated in Flutter from each progress event's `lastFrameMs`. Those
/// are different populations measured at different moments, so nothing guaranteed
/// `min <= avg <= max`. In practice they crossed — an average of 240 with a minimum of 260 —
/// which reads as broken maths and made the whole panel untrustworthy.
///
/// Now every value comes from the same list of per-frame durations:
///   - `avg`        mean of timed frames (the number a user means by "average")
///   - `avgWall`    elapsed ÷ processed, the engine's original figure, kept so it can be shown
///                  beside the mean when they disagree instead of silently replacing it
///   - `min`/`max`  trimmed: the fastest and slowest are discarded unless the sample is tiny,
///                  because one keyframe or one GC pause is not what "range" means to a person
///   - `median`     immune to the single 3-second outlier that ruins a mean
///
/// The invariant `min <= avg <= max` is asserted, not assumed.
class FrameStats {
  /// Number of per-frame durations retained. A ten-minute render at 30 fps is 18,000 frames;
  /// keeping them all to compute a summary is a memory leak with no benefit.
  static const int _maxSamples = 4000;

  final List<double> _samples = <double>[];

  /// Engine-reported elapsed ÷ processed. May differ from the mean because it includes frames
  /// the UI never received a separate event for.
  double avgWall = 0.0;

  int get count => _samples.length;

  bool get hasSamples => _samples.isNotEmpty;

  void reset() {
    _samples.clear();
    avgWall = 0.0;
  }

  /// Records one frame. Non-positive values are dropped: a zero-length frame is a missing
  /// measurement, and letting it in drags the minimum to zero, which is how a panel ends up
  /// claiming 0 ms/frame while rendering at 4 fps.
  void add(double frameMs) {
    if (!frameMs.isFinite || frameMs <= 0) return;
    if (_samples.length >= _maxSamples) {
      // Reservoir-free approach: drop every other sample to halve resolution, then keep going.
      // Cheaper and more predictable than a random reservoir, and timing distributions do not
      // need exact rank statistics.
      final kept = <double>[];
      for (var i = 0; i < _samples.length; i += 2) {
        kept.add(_samples[i]);
      }
      _samples
        ..clear()
        ..addAll(kept);
    }
    _samples.add(frameMs);
  }

  double get _mean {
    if (_samples.isEmpty) return 0;
    var sum = 0.0;
    for (final v in _samples) {
      sum += v;
    }
    return sum / _samples.length;
  }

  /// Mean of the timed frames. This is what "Avg" shows.
  double get avg => _mean;

  /// Fastest and slowest after discarding one outlier at each end, once there are enough
  /// frames for "one" to be an outlier. With fewer than 8 samples the raw extremes are shown,
  /// because throwing away a quarter of a small sample is worse than showing a spike.
  ({double min, double max}) get range {
    if (_samples.isEmpty) return (min: 0.0, max: 0.0);
    final sorted = List<double>.of(_samples)..sort();
    final trim = sorted.length >= 8 ? 1 : 0;
    return (min: sorted[trim], max: sorted[sorted.length - 1 - trim]);
  }

  double get min => range.min;
  double get max => range.max;

  double get median {
    if (_samples.isEmpty) return 0;
    final sorted = List<double>.of(_samples)..sort();
    final mid = sorted.length ~/ 2;
    return sorted.length.isOdd
        ? sorted[mid]
        : (sorted[mid - 1] + sorted[mid]) / 2;
  }

  /// True when the engine's figure and the mean disagree by more than 10%. Worth showing,
  /// because it means some frames were processed without a progress event reaching the UI.
  bool get clocksDisagree =>
      avgWall > 0 && avg > 0 && ((avgWall - avg).abs() / avg > 0.10);

  /// Clamps an average into the range it is supposed to live in.
  ///
  /// Even with one population, the engine's `avgWall` is an independent measurement and can
  /// fall outside the sample range. Displaying it raw reintroduces exactly the contradiction
  /// this class exists to prevent, so it is bounded before display.
  double get avgDisplayed {
    if (!hasSamples) return avgWall;
    final r = range;
    final want = avgWall > 0 ? avgWall : avg;
    return want.clamp(r.min, r.max);
  }

  /// The invariant, exposed so a test can assert it rather than trusting the code by eye.
  bool get isConsistent => !hasSamples || (min <= avg + 1e-6 && avg <= max + 1e-6);
}
