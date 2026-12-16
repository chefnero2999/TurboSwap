import 'package:material_ui/material_ui.dart';

/// Shared transport controls for every video surface in the app.
///
/// Before this existed the V2 screen had skip buttons the gallery did not, the gallery had
/// no skip at all, and neither showed a time you could read at a glance. One widget means one
/// behaviour to learn, and a fix here fixes every player.
class VideoTransportBar extends StatelessWidget {
  final bool ready;
  final bool playing;
  final bool muted;
  final int positionMs;
  final int durationMs;
  final VoidCallback onTogglePlay;
  final VoidCallback onToggleMute;
  final void Function(int deltaMs) onSkip;
  /// Fires continuously while the thumb moves. Cheap preview only — save the real work for
  /// [onSeekEnd], because V2 drives two coordinated players and cannot seek on every step.
  final void Function(int positionMs) onSeek;
  /// Fires once, when the thumb is released.
  final void Function(int positionMs)? onSeekEnd;

  const VideoTransportBar({
    super.key,
    required this.ready,
    required this.playing,
    required this.muted,
    required this.positionMs,
    required this.durationMs,
    required this.onTogglePlay,
    required this.onToggleMute,
    required this.onSkip,
    required this.onSeek,
    this.onSeekEnd,
  });

  static String formatMs(int ms) {
    final total = (ms / 1000).floor().clamp(0, 359999);
    final m = total ~/ 60;
    final s = total % 60;
    return '$m:${s.toString().padLeft(2, '0')}';
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final max = durationMs > 0 ? durationMs.toDouble() : 1.0;
    return Row(
      children: [
        IconButton(
          tooltip: playing ? 'Pause' : 'Play',
          visualDensity: VisualDensity.compact,
          onPressed: ready ? onTogglePlay : null,
          icon: Icon(playing ? Icons.pause_rounded : Icons.play_arrow_rounded),
        ),
        IconButton(
          tooltip: 'Back 10 seconds',
          visualDensity: VisualDensity.compact,
          onPressed: ready ? () => onSkip(-10000) : null,
          icon: const Icon(Icons.replay_10_rounded, size: 20),
        ),
        Expanded(
          child: Slider(
            value: positionMs.toDouble().clamp(0.0, max),
            min: 0,
            max: max,
            onChanged: ready ? (v) => onSeek(v.round()) : null,
            onChangeEnd: ready && onSeekEnd != null ? (v) => onSeekEnd!(v.round()) : null,
          ),
        ),
        IconButton(
          tooltip: 'Forward 10 seconds',
          visualDensity: VisualDensity.compact,
          onPressed: ready ? () => onSkip(10000) : null,
          icon: const Icon(Icons.forward_10_rounded, size: 20),
        ),
        Text(
          '${formatMs(positionMs)} / ${formatMs(durationMs)}',
          style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
        ),
        IconButton(
          tooltip: muted ? 'Unmute' : 'Mute',
          visualDensity: VisualDensity.compact,
          onPressed: ready ? onToggleMute : null,
          icon: Icon(muted ? Icons.volume_off_rounded : Icons.volume_up_rounded, size: 19),
        ),
      ],
    );
  }
}
