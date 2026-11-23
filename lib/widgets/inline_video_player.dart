import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

class InlineVideoPlayer extends StatefulWidget {
  final String source;
  final int trimStartMs;
  final int trimEndMs;
  final bool loop;
  final bool autoPlay;
  final double height;

  const InlineVideoPlayer({
    super.key,
    required this.source,
    this.trimStartMs = 0,
    this.trimEndMs = 0,
    this.loop = true,
    this.autoPlay = true,
    this.height = 220,
  });

  @override
  State<InlineVideoPlayer> createState() => _InlineVideoPlayerState();
}

class _InlineVideoPlayerState extends State<InlineVideoPlayer> {
  MethodChannel? _ch;
  bool _playing = false;
  bool _muted = false;
  int _posMs = 0;
  int _durMs = 0;

  @override
  void didUpdateWidget(covariant InlineVideoPlayer oldWidget) {
    super.didUpdateWidget(oldWidget);
    final ch = _ch;
    if (ch == null) return;
    if (oldWidget.source != widget.source) {
      ch.invokeMethod('setSource', {'source': widget.source});
    }
    if (oldWidget.trimStartMs != widget.trimStartMs || oldWidget.trimEndMs != widget.trimEndMs) {
      ch.invokeMethod('setLoopRange', {
        'startMs': widget.trimStartMs,
        'endMs': widget.trimEndMs,
      });
    }
  }

  void _onPlatformViewCreated(int viewId) {
    final ch = MethodChannel('turboswap/video_player_$viewId');
    _ch = ch;
    ch.setMethodCallHandler((call) async {
      if (!mounted) return;
      if (call.method == 'onPrepared') {
        final args = call.arguments as Map? ?? const {};
        setState(() {
          _durMs = (args['durationMs'] as num?)?.toInt() ?? 0;
          _playing = args['playing'] == true;
        });
      } else if (call.method == 'onProgress') {
        final args = call.arguments as Map? ?? const {};
        setState(() {
          _posMs = (args['positionMs'] as num?)?.toInt() ?? _posMs;
          _durMs = (args['durationMs'] as num?)?.toInt() ?? _durMs;
          _playing = args['playing'] == true;
        });
      }
    });
  }

  Future<void> _togglePlay() async {
    final ch = _ch;
    if (ch == null) return;
    if (_playing) {
      await ch.invokeMethod('pause');
      if (mounted) setState(() => _playing = false);
    } else {
      await ch.invokeMethod('play');
      if (mounted) setState(() => _playing = true);
    }
  }

  Future<void> _toggleMute() async {
    final next = !_muted;
    await _ch?.invokeMethod('setMuted', {'muted': next});
    if (mounted) setState(() => _muted = next);
  }

  String _fmtMs(int ms) {
    final s = (ms / 1000.0).clamp(0.0, 36000.0);
    if (s < 60) return '${s.toStringAsFixed(1)}s';
    final m = s ~/ 60;
    final rem = (s % 60).round();
    return '${m}m ${rem}s';
  }

  @override
  void dispose() {
    _ch?.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final maxMs = _durMs > 0 ? _durMs.toDouble() : 1.0;

    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        ClipRRect(
          borderRadius: BorderRadius.circular(14),
          child: Container(
            height: widget.height,
            width: double.infinity,
            color: Colors.black,
            child: AndroidView(
              viewType: 'turboswap/inline_video',
              creationParams: {
                'source': widget.source,
                'trimStartMs': widget.trimStartMs,
                'trimEndMs': widget.trimEndMs,
                'loop': widget.loop,
                'autoPlay': widget.autoPlay,
                'muted': _muted,
              },
              creationParamsCodec: const StandardMessageCodec(),
              onPlatformViewCreated: _onPlatformViewCreated,
            ),
          ),
        ),
        const SizedBox(height: 6),
        Row(
          children: [
            IconButton(
              onPressed: _togglePlay,
              visualDensity: VisualDensity.compact,
              icon: Icon(_playing ? Icons.pause_rounded : Icons.play_arrow_rounded, color: cs.primary),
            ),
            Expanded(
              child: Slider(
                value: _posMs.toDouble().clamp(0.0, maxMs),
                min: 0.0,
                max: maxMs,
                onChanged: (v) => setState(() => _posMs = v.round()),
                onChangeEnd: (v) => _ch?.invokeMethod('seekTo', {'ms': v.round()}),
              ),
            ),
            Text(
              '${_fmtMs(_posMs)} / ${_fmtMs(_durMs)}',
              style: TextStyle(fontSize: 10.8, color: cs.onSurfaceVariant),
            ),
            IconButton(
              onPressed: _toggleMute,
              visualDensity: VisualDensity.compact,
              icon: Icon(_muted ? Icons.volume_off_rounded : Icons.volume_up_rounded, size: 19),
            ),
          ],
        ),
      ],
    );
  }
}
