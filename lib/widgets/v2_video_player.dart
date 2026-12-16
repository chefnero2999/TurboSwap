import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'v2_playback_sync.dart';
import 'inline_video_player.dart';
import 'video_transport_bar.dart';

/// Private V2 media playback. Comparison uses two independent Android players;
/// seeks are coordinated and drift corrected, but are not frame-accurate.
class V2VideoPlayer extends StatefulWidget {
  final String input;
  final String? output;

  /// Build 119: which view to open on once there is an output.
  ///
  /// The Video tab shows this same player once a render finishes, and it wants the comparison on
  /// screen immediately rather than the target clip. Defaults to null, which keeps the original
  /// behaviour: 'Before' with no output yet, 'After' as soon as there is one.
  final String? initialMode;

  /// Whether the two clips may be driven at once.
  ///
  /// True on the V2 tab, which is the only caller by default, so its behaviour is unchanged.
  /// It exists because a side-by-side mode that is offered without an output, or without a second
  /// source, produces a player with nothing to compare and no way back to a working view.
  final bool allowSideBySide;

  /// Build 119: fired when the user changes mode with the chips the parent draws.
  ///
  /// The chips live outside this widget on both tabs (the Video tab draws its own row, the V2 tab
  /// draws its own above the photo comparison), so the parent owning the mode and passing it in
  /// is what keeps one player from disagreeing with the chip that says which view it is in.
  final ValueChanged<String>? onModeChanged;
  final bool showChips;
  /// Build 124: when set, the picture is exactly this tall and the transport bar, chips and caption
  /// sit below it. When null the picture fills whatever height the parent gives it.
  final double? pictureHeight;

  const V2VideoPlayer({
    super.key,
    required this.input,
    this.output,
    this.initialMode,
    this.onModeChanged,
    this.showChips = true,
    this.pictureHeight,
    this.allowSideBySide = true,
  });

  @override
  State<V2VideoPlayer> createState() => _V2VideoPlayerState();
}

class _V2VideoPlayerState extends State<V2VideoPlayer> {
  String _mode = 'Before';

  @override
  void initState() {
    super.initState();
    final requested = widget.initialMode;
    if (requested != null && widget.output != null) {
      final allowed = _modes;
      _mode = allowed.contains(requested) ? requested : allowed.first;
    }
  }

  /// Modes offered for the current widget. Side by side needs two sources, so it is only listed
  /// when there is an output and the owner did not forbid it.
  List<String> get _modes => [
    'Before',
    if (widget.output != null) 'After',
    if (widget.output != null && widget.allowSideBySide) 'Side by side',
  ];
  final Map<String, MethodChannel> _channels = {};
  final Set<String> _prepared = {};
  final V2PlaybackSync _sync = V2PlaybackSync();
  final Stopwatch _clock = Stopwatch()..start();
  bool _playing = false;
  bool _dragging = false;
  bool _seeking = false;
  bool _correcting = false;
  bool _seekFailed = false;
  bool _muted = false;
  bool _error = false;
  bool _restorePosition = false;
  int _position = 0;
  int _duration = 0;
  int _epoch = 0;

  List<String> get _roles => _mode == 'Side by side' && widget.allowSideBySide && widget.output != null
      ? ['before', 'after']
      : [(_mode == 'After' && widget.output != null) ? 'after' : 'before'];
  String get _master => _roles.first;
  bool get _ready =>
      !_seeking && !_correcting && _roles.every(_prepared.contains);

  @override
  void didUpdateWidget(covariant V2VideoPlayer oldWidget) {
    super.didUpdateWidget(oldWidget);
    // A chip pressed outside this widget changes the mode without touching the players, so the
    // players are reset and the new view is loaded. Preserving position keeps the moment the user
    // was looking at, which is the whole point of comparing.
    final requested = widget.initialMode;
    if (requested != null &&
        requested != oldWidget.initialMode &&
        requested != _mode &&
        _modes.contains(requested)) {
      _resetPlayers(preservePosition: true);
      _mode = requested;
    }
    if (oldWidget.input != widget.input || oldWidget.output != widget.output) {
      _resetPlayers();
      // Follow the output. Before this, the mode only ever fell back to 'Before' and never
      // moved forward, so: import a clip with no render yet (mode = 'Before'), render, and the
      // parent rebuilds this widget with the new output path - the players reset, the chips
      // appear, and the picture stays on the target clip because the mode is still 'Before'
      // and only 'Before' is loaded in single-view mode. The swap existed in the file and was
      // not on screen, which reads as a frozen, un-swapped preview.
      //
      // Only a path change resets this, so a manual 'Before' choice survives when the output
      // path stays the same. After a fresh render the mode follows the result.
      _mode = widget.output == null ? 'Before' : 'After';
    }
  }

  void _resetPlayers({bool preservePosition = false}) {
    final previousPosition = _position;
    _epoch++;
    for (final channel in _channels.values) {
      channel.setMethodCallHandler(null);
    }
    _channels.clear();
    _prepared.clear();
    _sync.reset();
    _playing = false;
    _seeking = false;
    _correcting = false;
    _seekFailed = false;
    _error = false;
    _position = preservePosition ? previousPosition : 0;
    _restorePosition = preservePosition && previousPosition > 0;
    _duration = 0;
  }

  void _restoreIfReady() {
    if (!_restorePosition || !_ready) return;
    _restorePosition = false;
    final position = _duration > 0 ? _position.clamp(0, _duration) : _position;
    _position = position;
    unawaited(_seek(position));
  }

  void _onCreated(String role, int id, int epoch) {
    if (epoch != _epoch) return;
    final channel = MethodChannel('turboswap/video_player_$id');
    _channels[role] = channel;
    channel.setMethodCallHandler((call) async {
      if (!mounted || epoch != _epoch) return;
      final args = call.arguments is Map ? call.arguments as Map : const {};
      if (call.method == 'onPrepared') {
        setState(() {
          _prepared.add(role);
          if (role == _master) {
            _duration = (args['durationMs'] as num?)?.toInt() ?? 0;
          }
        });
        _restoreIfReady();
      } else if (call.method == 'onError') {
        setState(() {
          _error = true;
          _prepared.remove(role);
          _playing = false;
        });
        for (final c in _channels.values) {
          c.invokeMethod<dynamic>('pause');
        }
      } else if (call.method == 'onProgress') {
        final pos = (args['positionMs'] as num?)?.toInt() ?? 0;
        final playing = args['playing'] == true;
        if (role == _master) {
          setState(() {
            if (!_dragging && !_seeking && !_correcting) _position = pos;
            _duration = (args['durationMs'] as num?)?.toInt() ?? _duration;
            _playing = playing;
          });
        }
        if (_mode == 'Side by side' &&
            !playing &&
            _playing &&
            role == 'after') {
          // The processed clip can be shorter (e.g. a five-second test). Do not
          // keep playing the original after the processed side has completed.
          _channels['before']?.invokeMethod<dynamic>('pause');
          setState(() => _playing = false);
          _sync.reset();
        } else if (role == _master && !playing && _mode == 'Side by side') {
          _channels['after']?.invokeMethod<dynamic>('pause');
          _sync.reset();
        } else if (_mode == 'Side by side' &&
            _playing &&
            !_dragging &&
            !_seeking &&
            !_correcting) {
          final target = _sync.observe(
            role,
            pos,
            playing,
            _clock.elapsedMilliseconds,
          );
          if (target != null) unawaited(_correctDrift(target));
        }
      }
    });
    // The native player can prepare before this method-channel handler is set.
    channel
        .invokeMapMethod<dynamic, dynamic>('state')
        .then((state) {
          if (!mounted || epoch != _epoch || state == null) return;
          if (state['error'] == true) {
            setState(() => _error = true);
            return;
          }
          if (state['prepared'] == true) {
            setState(() {
              _prepared.add(role);
              if (role == _master) {
                _duration = (state['durationMs'] as num?)?.toInt() ?? 0;
              }
            });
            _restoreIfReady();
          }
        })
        .catchError((Object _) {
          if (mounted && epoch == _epoch) setState(() => _error = true);
        });
  }

  Future<bool> _seek(int ms) async {
    if (!_ready) return false;
    _sync.reset();
    final epoch = _epoch;
    setState(() {
      _seeking = true;
      _seekFailed = false;
    });
    var success = false;
    try {
      final results = await Future.wait(
        _roles.map((role) async {
          final channel = _channels[role];
          return channel != null &&
              (await channel.invokeMethod<bool>('seekAndWait', {'ms': ms}) ==
                  true);
        }),
      );
      success = results.every((value) => value) && epoch == _epoch;
      return success;
    } catch (_) {
      return false;
    } finally {
      if (mounted && epoch == _epoch) {
        setState(() {
          _seeking = false;
          _seekFailed = !success;
        });
      }
    }
  }

  Future<void> _correctDrift(int target) async {
    if (!_ready) return;
    final channel = _channels['after'];
    if (channel == null) return;
    final epoch = _epoch;
    setState(() => _correcting = true);
    var success = false;
    try {
      success =
          await channel.invokeMethod<bool>('seekAndWait', {'ms': target}) ==
          true;
    } catch (_) {
      success = false;
    } finally {
      if (mounted && epoch == _epoch) {
        setState(() {
          _correcting = false;
          if (!success) _seekFailed = true;
        });
      }
    }
  }

  Future<void> _togglePlay() async {
    if (!_ready) return;
    final epoch = _epoch;
    final play = !_playing;
    _sync.reset();
    if (play && !await _seek(_position)) return;
    if (!mounted || epoch != _epoch) return;
    final channels = _roles.map((role) => _channels[role]).toList();
    var success = false;
    try {
      final results = await Future.wait(
        channels.map(
          (channel) async =>
              channel != null &&
              await channel.invokeMethod<bool>(play ? 'play' : 'pause') == true,
        ),
      );
      success = results.every((value) => value);
    } catch (_) {
      success = false;
    }
    if (!success) {
      // Do not leave the original playing alone if its partner failed to start.
      await Future.wait(
        channels.whereType<MethodChannel>().map((channel) async {
          try {
            await channel.invokeMethod<dynamic>('pause');
          } catch (_) {
            /* reload below */
          }
        }),
      );
    }
    if (mounted && epoch == _epoch) {
      setState(() {
        _playing = success && play;
        if (!success) _seekFailed = true;
      });
    }
  }

  Future<void> _skip(int deltaMs) async {
    if (!_ready || _duration <= 0) return;
    final target = (_position + deltaMs).clamp(0, _duration);
    setState(() => _position = target);
    await _seek(target);
  }

  Future<void> _toggleMute() async {
    final muted = !_muted;
    await _channels[_master]?.invokeMethod<dynamic>('setMuted', {
      'muted': muted,
    });
    if (mounted) setState(() => _muted = muted);
  }


  /// One pane. One Expanded each, so the split is always exactly half and the two halves
  /// cannot be given different widths.
  Widget _view(String role) {
    final epoch = _epoch;
    final source = role == 'before' ? widget.input : widget.output!;
    return Expanded(
      child: Stack(
      fit: StackFit.expand,
      children: [
        AndroidView(
            key: ValueKey('$epoch-$role-$source'),
            viewType: 'turboswap/inline_video',
            creationParams: {
              'source': source,
              'loop': false,
              'autoPlay': false,
              'coordinatedSeek': true,
              'muted': role != _master || _muted,
            },
            creationParamsCodec: const StandardMessageCodec(),
            onPlatformViewCreated: (id) => _onCreated(role, id, epoch),
          ),
          Positioned(
            left: 6,
            top: 6,
            child: DecoratedBox(
              decoration: BoxDecoration(
                color: Colors.black.withValues(alpha: 0.7),
                borderRadius: BorderRadius.circular(5),
              ),
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                child: Text(
                  role == 'before' ? 'Before' : 'After',
                  style: const TextStyle(color: Colors.white, fontSize: 11),
                ),
              ),
            ),
          ),
      ],
      ),
    );
  }

  /// Opens the result full screen, keeping whichever view the user was on.
  Future<void> _openFullscreen() async {
    if (widget.output == null) return;
    if (_playing) await _togglePlay();
    if (!mounted) return;
    await Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => FullscreenVideoPage(
          source: _mode == 'Before' ? widget.input : widget.output!,
        ),
      ),
    );
    if (mounted) setState(() {});
  }

  @override
  void dispose() {
    _resetPlayers();
    _clock.stop();
    super.dispose();
  }

  Widget _pictureSlot({required Widget child}) {
    final h = widget.pictureHeight;
    return h == null
        ? Expanded(child: child)
        : SizedBox(height: h, child: child);
  }

  @override
  Widget build(BuildContext context) {
    // Build 123: the column fills the box its parent gives it, and the picture takes whatever
    // height the chips, transport bar and caption leave. The old 16:10 AspectRatio left an empty
    // band under the picture inside a taller box.
    return LayoutBuilder(builder: (context, box) {
    // Build 123: the caption is the first row to go in a short box, so the picture and the
    // Reload / error text keep their room. 320 is the smallest box that fits every row with the failure text.
    final showCaption = widget.pictureHeight != null || !box.hasBoundedHeight || box.maxHeight >= 320;
    return Column(
      mainAxisSize: widget.pictureHeight == null ? MainAxisSize.max : MainAxisSize.min,
      children: [
        if (widget.output != null && widget.showChips)
          Wrap(
            alignment: WrapAlignment.center,
            spacing: 4,
            children: [
              for (final mode in _modes)
                ChoiceChip(
                  label: Text(mode),
                  selected: _mode == mode,
                  onSelected: (_) {
                    if (_mode == mode) return;
                    setState(() {
                      _resetPlayers(preservePosition: true);
                      _mode = mode;
                    });
                    widget.onModeChanged?.call(mode);
                  },
                ),
            ],
          ),
        _pictureSlot(
        child: ClipRRect(
          borderRadius: BorderRadius.circular(12),
          child: SizedBox.expand(
            child: Stack(
              children: [
                Positioned.fill(
                  // No zoom wrapper over the video surfaces.
                  //
                  // SharedZoomPanes puts a Flutter Transform above the panes, and a platform
                  // view is composited by Android rather than by Flutter: a transform over it is
                  // the documented way to get a misplaced or blank surface, and it also fought
                  // the player for the pinch gesture. Video surfaces stay untransformed; the
                  // shared zoom stays where it belongs, on the still-frame comparisons.
                  child: ColoredBox(
                    color: Colors.black,
                    child: Row(children: [for (final role in _roles) _view(role)]),
                  ),
                ),
                // Same full-screen control the Video tab and Gallery players have. It was the
                // one transport feature this player was missing.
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
        ),
        VideoTransportBar(
          ready: _ready,
          playing: _playing,
          muted: _muted,
          positionMs: _position,
          durationMs: _duration,
          onTogglePlay: _togglePlay,
          onToggleMute: _toggleMute,
          onSkip: _skip,
          onSeek: (ms) => setState(() {
            _dragging = true;
            _position = ms;
          }),
          onSeekEnd: (ms) async {
            await _seek(ms);
            if (mounted) setState(() => _dragging = false);
          },
        ),
        if (_seekFailed) ...[
          const Text(
            'Preview seek failed or timed out, or playback could not start. Reload the players and retry.',
            style: TextStyle(fontSize: 11),
          ),
          TextButton(
            onPressed: () => setState(() => _resetPlayers()),
            child: const Text('Reload preview'),
          ),
        ],
        if (_error)
          const Text(
            'Video preview unavailable on this device. The original file is unchanged.',
            style: TextStyle(fontSize: 11),
          ),
        if (_mode == 'Side by side' && showCaption)
          const Text(
            'Approximate sync; before audio only. Not a live render preview.',
            style: TextStyle(fontSize: 11),
          ),
      ],
    );
    });
  }
}
