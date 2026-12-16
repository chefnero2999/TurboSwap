import 'package:material_ui/material_ui.dart';

import 'trim_bar.dart';

/// How long the render has taken, is taking, and did take — in one always-visible place.
///
/// The complaint was not that the numbers did not exist, it was that no single place answered
/// "how long is this going to take, and how long did it end up taking". Video tab spread the
/// answer across a metrics chip row that required scrolling; V2 only had it inside the progress
/// sheet, which disappears once the job finishes.
///
/// This bar is shown before, during and after a job, and always reports the same four things:
///   elapsed, estimated total, remaining, and the finished wall time once there is one.
///
/// All times are wall clock measured in Dart, so nothing here can silently disagree with what
/// the user experiences while watching the progress move.
class RenderClockBar extends StatelessWidget {
  final bool running;
  final bool finished;
  final Duration elapsed;

  /// Estimated total, when the engine can produce a plausible one. Null before the first
  /// frame is processed, because before that any number would be invented.
  final Duration? estimate;

  final int framesDone;
  final int framesTotal;

  /// Set when the job ended for a reason other than reaching the end: cancelled, stopped to
  /// save, or failed. It changes the wording, not the arithmetic.
  final String? endedBecause;

  const RenderClockBar({
    super.key,
    required this.running,
    required this.finished,
    required this.elapsed,
    this.estimate,
    this.framesDone = 0,
    this.framesTotal = 0,
    this.endedBecause,
  });

  /// One place for the format, so elapsed and estimate never render in different styles.
  static String dur(Duration d) =>
      d.inSeconds < 60 ? seconds(d) : TrimBar.clock(d.inMilliseconds);

  static String seconds(Duration d) => '${(d.inMilliseconds / 1000.0).toStringAsFixed(1)}s';

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final fraction = framesTotal > 0 ? (framesDone / framesTotal).clamp(0.0, 1.0) : null;
    final remaining = estimate != null && estimate! > elapsed
        ? estimate! - elapsed
        : null;

    final headline = switch (true) {
      _ when running =>
        'Running · ${dur(elapsed)}'
            '${estimate != null ? ' of about ${dur(estimate!)}' : ''}',
      _ when finished && estimate != null =>
        'Finished in ${dur(elapsed)}'
            '${endedBecause != null ? ' ($endedBecause)' : ''}'
            ' · estimated ${dur(estimate!)}',
      _ when finished =>
        'Finished in ${dur(elapsed)}'
            '${endedBecause != null ? ' ($endedBecause)' : ''}',
      _ => 'Not started',
    };

    return Container(
      width: double.infinity,
      padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 9),
      decoration: BoxDecoration(
        color: cs.surfaceContainerHigh,
        borderRadius: BorderRadius.circular(12),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                running
                    ? Icons.timer_outlined
                    : (finished ? Icons.check_circle_outline_rounded : Icons.timer_off_outlined),
                size: 16,
                color: running ? cs.primary : cs.onSurfaceVariant,
              ),
              const SizedBox(width: 7),
              Expanded(
                child: Text(
                  headline,
                  style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700),
                ),
              ),
            ],
          ),
          if (running && fraction != null) ...[
            const SizedBox(height: 7),
            ClipRRect(
              borderRadius: BorderRadius.circular(4),
              child: LinearProgressIndicator(
                value: fraction,
                minHeight: 6,
              ),
            ),
          ],
          const SizedBox(height: 5),
          Wrap(
            spacing: 12,
            runSpacing: 3,
            children: [
              _bit(cs, 'Elapsed', seconds(elapsed)),
              if (running && remaining != null)
                _bit(cs, 'Left', seconds(remaining)),
              if (framesTotal > 0)
                _bit(cs, 'Frames', '$framesDone / $framesTotal'),
              if (estimate != null && !finished) _bit(cs, 'Est. total', seconds(estimate!)),
            ],
          ),
        ],
      ),
    );
  }

  Widget _bit(ColorScheme cs, String label, String value) => Text.rich(
        TextSpan(children: [
          TextSpan(
            text: '$label ',
            style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
          ),
          TextSpan(
            text: value,
            style: const TextStyle(fontSize: 11.5, fontWeight: FontWeight.w600),
          ),
        ]),
      );
}
