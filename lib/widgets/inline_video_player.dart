import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'video_transport_bar.dart';

/// Build 121: lets a caller draw its own transport bar around the picture.
///
/// The Video tab already has a status overlay pinned to the bottom of the preview; the player's
/// built-in bar is hidden there because the pane is `chromeless`. This controller is the bridge:
/// the player publishes its state into it and the caller's [VideoTransportBar] drives it, so
/// there is still exactly one piece of playback state.
class InlinePlayerController extends ChangeNotifier {
  bool ready = false;
  bool playing = false;
  bool muted = false;
  int positionMs = 0;
  int durationMs = 0;

  Future<void> Function()? _onTogglePlay;
  Future<void> Function()? _onToggleMute;
  Future<void> Function(int ms)? _onSeek;

  void attach({
    required Future<void> Function() onTogglePlay,
    required Future<void> Function() onToggleMute,
    required Future<void> Function(int ms) onSeek,
  }) {
    _onTogglePlay = onTogglePlay;
    _onToggleMute = onToggleMute;
    _onSeek = onSeek;
  }

  void publish({bool? ready, bool? playing, bool? muted, int? positionMs, int? durationMs}) {
    var changed = false;
    if (ready != null && ready != this.ready) { this.ready = ready; changed = true; }
    if (playing != null && playing != this.playing) { this.playing = playing; changed = true; }
    if (muted != null && muted != this.muted) { this.muted = muted; changed = true; }
    if (positionMs != null && positionMs != this.positionMs) { this.positionMs = positionMs; changed = true; }
    if (durationMs != null && durationMs != this.durationMs) { this.durationMs = durationMs; changed = true; }
    if (changed) notifyListeners();
  }

  Future<void> togglePlay() async => _onTogglePlay?.call();
  Future<void> toggleMute() async => _onToggleMute?.call();
  Future<void> seek(int ms) async => _onSeek?.call(ms);
  void skip(int deltaMs) {
    final max = durationMs > 0 ? durationMs : positionMs + deltaMs;
    final next = (positionMs + deltaMs).clamp(0, max < 0 ? 0 : max);
    positionMs = next;
    notifyListeners();
    _onSeek?.call(next);
  }
}

/// Inline player for local and vault video.
///
/// [expandable] adds a full-screen button: the gallery used to hand video off to another app
/// just to watch it properly, which is the thing this widget exists to stop. Tap the video
/// itself to pause or resume — the platform view handles that natively.
class InlineVideoPlayer extends StatefulWidget {
  final String source;
  final int trimStartMs;
  final int trimEndMs;
  final bool loop;
  final bool autoPlay;
  final double height;
  final bool expandable;
  /// Build 115: bare surface only - no transport bar, no hint text, no rounded frame.
  /// The side-by-side viewer draws its own chrome around a half-width pane, and a full
  /// transport bar in a 170 px wide pane is unreadable.
  final bool chromeless;
  /// Build 121: optional bridge so a caller can draw the transport bar itself.
  final InlinePlayerController? controller;

  const InlineVideoPlayer({
    super.key,
    required this.source,
    this.trimStartMs = 0,
    this.trimEndMs = 0,
    this.loop = true,
    this.autoPlay = true,
    this.height = 220,
    this.expandable = true,
    this.chromeless = false,
    this.controller,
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
    if (oldWidget.trimStartMs != widget.trimStartMs ||
        oldWidget.trimEndMs != widget.trimEndMs) {
      ch.invokeMethod('setLoopRange', {
        'startMs': widget.trimStartMs,
        'endMs': widget.trimEndMs,
      });
    }
  }

  void _onPlatformViewCreated(int viewId) {
    final ch = MethodChannel('turboswap/video_player_$viewId');
    _ch = ch;
    // Build 121: hand the caller's transport bar the controls for this player.
    widget.controller?.attach(
      onTogglePlay: _togglePlay,
      onToggleMute: _toggleMute,
      onSeek: _seek,
    );
    ch.setMethodCallHandler((call) async {
      if (!mounted) return;
      if (call.method == 'onPrepared') {
        final args = call.arguments as Map? ?? const {};
        setState(() {
          _durMs = (args['durationMs'] as num?)?.toInt() ?? 0;
          _playing = args['playing'] == true;
        });
        widget.controller?.publish(
          ready: _durMs > 0, playing: _playing, muted: _muted,
          positionMs: _posMs, durationMs: _durMs,
        );
      } else if (call.method == 'onProgress') {
        final args = call.arguments as Map? ?? const {};
        setState(() {
          _posMs = (args['positionMs'] as num?)?.toInt() ?? _posMs;
          _durMs = (args['durationMs'] as num?)?.toInt() ?? _durMs;
          _playing = args['playing'] == true;
        });
        widget.controller?.publish(
          ready: _durMs > 0, playing: _playing, muted: _muted,
          positionMs: _posMs, durationMs: _durMs,
        );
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
    widget.controller?.publish(playing: _playing);
  }

  Future<void> _toggleMute() async {
    final next = !_muted;
    await _ch?.invokeMethod('setMuted', {'muted': next});
    if (mounted) setState(() => _muted = next);
    widget.controller?.publish(muted: _muted);
  }

  Future<void> _seek(int ms) async {
    setState(() => _posMs = ms);
    await _ch?.invokeMethod('seekTo', {'ms': ms});
    widget.controller?.publish(positionMs: _posMs);
  }

  void _skip(int deltaMs) {
    final max = _durMs > 0 ? _durMs : _posMs + deltaMs;
    _seek((_posMs + deltaMs).clamp(0, max < 0 ? 0 : max));
  }

  Future<void> _openFullscreen() async {
    await _ch?.invokeMethod('pause');
    if (!mounted) return;
    await Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => FullscreenVideoPage(source: widget.source),
      ),
    );
    if (mounted) setState(() => _playing = false);
  }

  Widget _surface() {
    return AndroidView(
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
    );
  }

  @override
  void dispose() {
    _ch?.setMethodCallHandler(null);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    if (widget.chromeless) {
      // The platform view fills whatever box the caller gave it.
      return SizedBox.expand(
        child: ColoredBox(color: Colors.black, child: _surface()),
      );
    }
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        ClipRRect(
          borderRadius: BorderRadius.circular(14),
          child: SizedBox(
            height: widget.height,
            width: double.infinity,
            child: Stack(
              children: [
                Positioned.fill(child: ColoredBox(color: Colors.black, child: _surface())),
                if (widget.expandable)
                  Positioned(
                    right: 4,
                    top: 4,
                    child: IconButton(
                      tooltip: 'Full screen',
                      onPressed: _openFullscreen,
                      style: IconButton.styleFrom(
                        backgroundColor: Colors.black45,
                        foregroundColor: Colors.white,
                      ),
                      icon: const Icon(Icons.fullscreen_rounded, size: 20),
                    ),
                  ),
              ],
            ),
          ),
        ),
        VideoTransportBar(
          ready: _durMs > 0,
          playing: _playing,
          muted: _muted,
          positionMs: _posMs,
          durationMs: _durMs,
          onTogglePlay: _togglePlay,
          onToggleMute: _toggleMute,
          onSkip: _skip,
          onSeek: (ms) => setState(() => _posMs = ms),
          onSeekEnd: _seek,
        ),
        const SizedBox(height: 2),
        Text(
          'Tap the video to pause or resume.',
          style: TextStyle(fontSize: 10.5, color: Theme.of(context).colorScheme.onSurfaceVariant),
        ),
      ],
    );
  }
}

/// Full-screen playback for an app-local or vault video.
///
/// Deliberately the same platform view as the inline player: the point is not a new engine,
/// it is that watching a result never leaves the app.
class FullscreenVideoPage extends StatefulWidget {
  final String source;
  const FullscreenVideoPage({super.key, required this.source});

  @override
  State<FullscreenVideoPage> createState() => _FullscreenVideoPageState();
}

class _FullscreenVideoPageState extends State<FullscreenVideoPage> {
  MethodChannel? _ch;
  bool _playing = true;
  bool _muted = false;
  int _posMs = 0;
  int _durMs = 0;

  void _onCreated(int viewId) {
    final ch = MethodChannel('turboswap/video_player_$viewId');
    _ch = ch;
    ch.setMethodCallHandler((call) async {
      if (!mounted) return;
      final args = call.arguments as Map? ?? const {};
      if (call.method == 'onPrepared' || call.method == 'onProgress') {
        setState(() {
          _posMs = (args['positionMs'] as num?)?.toInt() ?? _posMs;
          _durMs = (args['durationMs'] as num?)?.toInt() ?? _durMs;
          if (args['playing'] != null) _playing = args['playing'] == true;
        });
      }
    });
  }

  @override
  void dispose() {
    _ch?.setMethodCallHandler(null);
    super.dispose();
  }

  Future<void> _togglePlay() async {
    if (_playing) {
      await _ch?.invokeMethod('pause');
    } else {
      await _ch?.invokeMethod('play');
    }
    if (mounted) setState(() => _playing = !_playing);
  }

  void _skip(int deltaMs) {
    final max = _durMs > 0 ? _durMs : _posMs + deltaMs;
    final next = (_posMs + deltaMs).clamp(0, max < 0 ? 0 : max);
    setState(() => _posMs = next);
    _ch?.invokeMethod('seekTo', {'ms': next});
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: Colors.black,
      appBar: AppBar(
        backgroundColor: Colors.black,
        foregroundColor: Colors.white,
        title: const Text('Playback'),
      ),
      body: SafeArea(
        child: Column(
          children: [
            Expanded(
              child: Center(
                child: AspectRatio(
                  aspectRatio: 9 / 16,
                  child: AndroidView(
                    viewType: 'turboswap/inline_video',
                    creationParams: {
                      'source': widget.source,
                      'loop': true,
                      'autoPlay': true,
                      'muted': _muted,
                    },
                    creationParamsCodec: const StandardMessageCodec(),
                    onPlatformViewCreated: _onCreated,
                  ),
                ),
              ),
            ),
            VideoTransportBar(
              ready: _durMs > 0,
              playing: _playing,
              muted: _muted,
              positionMs: _posMs,
              durationMs: _durMs,
              onTogglePlay: _togglePlay,
              onToggleMute: () async {
                final next = !_muted;
                await _ch?.invokeMethod('setMuted', {'muted': next});
                if (mounted) setState(() => _muted = next);
              },
              onSkip: _skip,
              onSeek: (ms) => setState(() => _posMs = ms),
              onSeekEnd: (ms) {
                setState(() => _posMs = ms);
                _ch?.invokeMethod('seekTo', {'ms': ms});
              },
            ),
          ],
        ),
      ),
    );
  }
}
