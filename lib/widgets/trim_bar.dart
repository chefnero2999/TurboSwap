import 'package:material_ui/material_ui.dart';

/// A trim control that can be read at a glance.
///
/// What was there before was a bare `RangeSlider` with no labels and a row of preset chips.
/// To trim twelve seconds off the start of a two-minute clip you had to hit a chip, work out
/// what it had done, then nudge two unlabelled thumbs — with no indication of where in the
/// clip either thumb was, and no way to say "make this two seconds shorter" other than aiming.
///
/// This gives every adjustment a value you can read and a step you can repeat:
///   - both handles report their position as time, not as a slider fraction
///   - the selection is drawn as a band so the kept region is the obvious thing
///   - +/- steppers exist, because a drag cannot express "exactly 500 ms"
///   - "The whole clip" is one tap and is the default state
///
/// [onChanged] fires continuously while dragging so a preview can follow; [onChangeEnd]
/// fires once the finger is up, which is where an expensive preview request belongs.
class TrimBar extends StatelessWidget {
  final int durationMs;
  final int startMs;
  final int endMs;
  final bool enabled;
  final ValueChanged<({int start, int end})> onChanged;
  final VoidCallback? onChangeEnd;

  /// Shortest selection the engine will render. Anything under this is treated as no trim.
  static const int minLengthMs = 400;

  const TrimBar({
    super.key,
    required this.durationMs,
    required this.startMs,
    required this.endMs,
    required this.onChanged,
    this.onChangeEnd,
    this.enabled = true,
  });

  static String clock(int ms) {
    final clamped = ms.clamp(0, 359999000);
    final total = clamped ~/ 1000;
    final h = total ~/ 3600;
    final m = (total % 3600) ~/ 60;
    final s = total % 60;
    final two = (int v) => v.toString().padLeft(2, '0');
    return h > 0 ? '$h:${two(m)}:${two(s)}' : '${two(m)}:${two(s)}';
  }

  bool get _isWhole =>
      startMs <= 0 && endMs >= durationMs - TrimBar.minLengthMs ~/ 2;

  void _emit(int start, int end, {bool commit = false}) {
    final clampedStart = start.clamp(0, (durationMs - minLengthMs).clamp(0, durationMs));
    final clampedEnd = end.clamp(clampedStart + minLengthMs, durationMs);
    onChanged((start: clampedStart, end: clampedEnd));
    if (commit) onChangeEnd?.call();
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    if (durationMs <= 0) return const SizedBox.shrink();
    final selection = (endMs - startMs).clamp(minLengthMs, durationMs);
    // Step sizes chosen against what a person does with a clip: a second at a time, or a
    // tenth of it when the clip is long enough that a second is noise.
    final coarseStep = durationMs > 60_000 ? 2000 : 1000;

    Widget stepper(String label, IconData icon, VoidCallback? tap) => IconButton(
          onPressed: enabled ? tap : null,
          icon: Icon(icon, size: 19),
          tooltip: label,
          visualDensity: VisualDensity.compact,
          constraints: const BoxConstraints(minWidth: 34, minHeight: 34),
        );

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(Icons.content_cut_rounded, size: 16, color: cs.primary),
            const SizedBox(width: 7),
            Expanded(
              child: Text(
                _isWhole
                    ? 'Whole clip · ${clock(durationMs)}'
                    : '${clock(startMs)} → ${clock(endMs)} · ${clock(selection)} of ${clock(durationMs)}',
                style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700),
              ),
            ),
            if (!_isWhole)
              TextButton(
                onPressed: enabled ? () => _emit(0, durationMs, commit: true) : null,
                style: TextButton.styleFrom(
                  visualDensity: VisualDensity.compact,
                  padding: const EdgeInsets.symmetric(horizontal: 8),
                ),
                child: const Text('Whole clip', style: TextStyle(fontSize: 12)),
              ),
          ],
        ),
        const SizedBox(height: 2),
        Stack(
          alignment: Alignment.center,
          children: [
            // The kept region, drawn behind the slider so the selection reads as a band
            // rather than as two loose thumbs.
            IgnorePointer(
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: 12),
                child: Row(
                  children: [
                    Expanded(
                      flex: (startMs / durationMs * 1000).round().clamp(0, 1000),
                      child: const SizedBox(height: 6),
                    ),
                    Expanded(
                      flex: (selection / durationMs * 1000).round().clamp(1, 1000),
                      child: Container(
                        height: 6,
                        decoration: BoxDecoration(
                          color: cs.primary.withValues(alpha: 0.35),
                          borderRadius: BorderRadius.circular(3),
                        ),
                      ),
                    ),
                    Expanded(
                      flex: ((durationMs - endMs) / durationMs * 1000).round().clamp(0, 1000),
                      child: const SizedBox(height: 6),
                    ),
                  ],
                ),
              ),
            ),
            RangeSlider(
              values: RangeValues(
                startMs.toDouble().clamp(0, durationMs.toDouble()),
                endMs.toDouble().clamp(0, durationMs.toDouble()),
              ),
              min: 0,
              max: durationMs.toDouble(),
              labels: RangeLabels(clock(startMs), clock(endMs)),
              onChanged: enabled
                  ? (rv) {
                      if (rv.end - rv.start < minLengthMs) return;
                      onChanged((start: rv.start.round(), end: rv.end.round()));
                    }
                  : null,
              onChangeEnd: enabled ? (_) => onChangeEnd?.call() : null,
            ),
          ],
        ),
        Row(
          mainAxisAlignment: MainAxisAlignment.spaceBetween,
          children: [
            Row(children: [
              stepper('Start earlier', Icons.keyboard_double_arrow_left_rounded,
                  () => _emit(startMs - coarseStep, endMs)),
              stepper('Start later', Icons.keyboard_arrow_left_rounded,
                  () => _emit(startMs + coarseStep, endMs)),
              Text('start', style: TextStyle(fontSize: 10.5, color: cs.onSurfaceVariant)),
            ]),
            Text(clock(selection),
                style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant)),
            Row(children: [
              Text('end', style: TextStyle(fontSize: 10.5, color: cs.onSurfaceVariant)),
              stepper('End earlier', Icons.keyboard_arrow_right_rounded,
                  () => _emit(startMs, endMs - coarseStep)),
              stepper('End later', Icons.keyboard_double_arrow_right_rounded,
                  () => _emit(startMs, endMs + coarseStep)),
            ]),
          ],
        ),
        if (onChangeEnd != null && !_isWhole)
          Align(
            alignment: Alignment.centerLeft,
            child: Text(
              'Drag to choose the section. The preview follows once you let go.',
              style: TextStyle(fontSize: 10.5, color: cs.onSurfaceVariant),
            ),
          ),
      ],
    );
  }
}
