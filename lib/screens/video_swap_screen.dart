import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../models/frame_stats.dart';
import '../services/engine_bridge.dart';
import '../widgets/render_clock_bar.dart';
import '../widgets/section_panels.dart';

import '../widgets/side_by_side_viewer.dart';
import '../widgets/v2_video_player.dart';
import '../widgets/trim_bar.dart';
import '../widgets/video_transport_bar.dart';
import '../widgets/inline_video_player.dart';
import '../widgets/result_details_sheet.dart';
import '../widgets/video_face_lock.dart';

class VideoSwapScreen extends StatefulWidget {
  final AppSettingsModel settings;
  final StudioSnapshot studio;
  final bool coreModelsReady;
  final ModelsSnapshot? models;
  final VoidCallback onVaultUpdated;
  final VoidCallback onOpenGallery;
  final void Function(StudioSnapshot snap)? onSendFrameToStudio;
  final ValueChanged<bool>? onTabSwipeLockChanged;

  const VideoSwapScreen({
    super.key,
    required this.settings,
    required this.studio,
    required this.coreModelsReady,
    this.models,
    required this.onVaultUpdated,
    required this.onOpenGallery,
    this.onSendFrameToStudio,
    this.onTabSwipeLockChanged,
  });

  @override
  State<VideoSwapScreen> createState() => VideoSwapScreenState();
}

class VideoSwapScreenState extends State<VideoSwapScreen> {
  StreamSubscription<Map<dynamic, dynamic>>? _sub;

  // Video state
  String? _videoUri;
  String? _thumbPath;
  String? _scrubThumbPath;
  String? _livePreviewPath;
  List<String> _sbsPaths = const [];
  /// Build 119: the newest live frame as two halves - left is the target, right is the frame just
  /// rendered. The engine used to publish only the stitched mosaic, which the preview then showed
  /// as a single pane, so the screen held two copies of "before" and each real picture was
  /// squeezed to a quarter width. Pane paths are only offered when both halves are on disk.
  List<String> _sbsPanes = const [];
  int _sbsLoopIdx = 0;
  Timer? _sbsLoopTimer;
  String? _outputPath;
  int _vidW = 0;
  int _vidH = 0;
  int _durationMs = 0;
  // Face lock: up to three people to keep in a multi-person target. Empty = lock off.
  List<FaceLockChoice> _locks = [];
  List<double>? get _lockKps => _locks.isEmpty ? null : _locks.first.kps;
  List<double>? get _lockEmb => _locks.isEmpty ? null : _locks.first.embedding;
  List<List<double>> get _lockEmbs => [for (final l in _locks) l.embedding];
  int? get _lockFaceNumber => _locks.isEmpty ? null : _locks.first.faceNumber;
  int get _lockTimeMs => _locks.isEmpty ? 0 : _locks.first.timeMs;

  /// Adds a picked face (up to three), or replaces all locks when [add] is false.
  void _addLock(FaceLockChoice choice, {required bool add}) {
    _locks = add ? [..._locks, choice].take(3).toList() : [choice];
  }

  String _lockSummary() => _locks.length == 1
      ? 'Face lock: face ${_locks.first.faceNumber} (frame ${formatLockTime(_locks.first.timeMs)})'
      : 'Face lock: ${_locks.length} faces locked';
  double _vidFps = 30.0;
  bool _hasAudio = false;
  List<double> _waveformPeaks = const [];

  // Trim, Cuts & Freeze
  int _trimStartMs = 0;
  int _trimEndMs = 0;
  int _scrubMs = 0;
  final List<(int, int)> _cutSegments = [];
  int _freezeAtMs = -1;
  // How long a freeze frame holds. There is no control for this yet, so it is a constant
  // rather than a field: a mutable field that nothing ever assigns reads like a setting that
  // the UI forgot to wire up.
  static const int _freezeHoldMs = 1500;

  // Multi-source list & stitched extra clips dedicated to Video tab
  List<Map<String, dynamic>> _videoSources = const [];
  List<Map<String, dynamic>> _videoSideSources = const [];
  List<Map<String, dynamic>> _extraClips = const [];

  // Core Render controls
  late String _mode;
  late int _keyframeInterval;
  late int _maxResolution;
  late int _fpsCap;
  bool _keepOcclusion = false;
  bool _hdRestore256 = false;
  // Build-level model overrides. The pickers that used to set these are gone, so they are
  // always 'inherit' and the engine receives null (use whatever global selection is active).
  // Final, so nobody later assumes there is a UI writing to them.
  static const String _videoSwapper = 'inherit';
  static const String _videoMasker = 'inherit';
  static const String _videoRestorer = 'inherit';
  late bool _livePreview;
  late bool _showMetrics;
  late bool _faceRecMetric;
  late bool _keepPartialOnCancel;

  // Pro Editor Mode & Format + Speed
  String _exportFormat = 'mp4'; // 'mp4' | 'hevc' | 'gif'
  String _dualFaceMode =
      'single'; // 'single' | 'dual_2person' | 'cross_ab' | 'morph_ab'
  String _morphCurve = 'linear';

  // Engine Performance & Mask
  late double _identityBlend;
  late double _skinMatch;
  late double _relight;
  late double _feather;
  late double _antiMosaic;
  late double _maskExpand;
  bool _temporalOccReuse = false;
  bool _fast4TapShader = true;
  bool _identityReLock = true;

  // Section expansion toggles
  bool _showTrimCuts = true;
  bool _showEngine = false;
  /// Before | After | Side by side. Mirrors V2's preview logic: before a render only the clip
  /// exists, during the render the live side-by-side frames are shown, and after it the user
  /// chooses which of the three to look at.
  /// Which view the finished preview opens on.
  ///
  /// 'Side by side' by default, because the owner's ask for a finished render was "we can play
  /// the video side by side to compare" - the comparison is the point of the finished state, and
  /// it plays rather than sitting on a still. 'Before' remains the state before any render.
  String _previewMode = 'Before';
  // Build 121: the before-pane player publishes into this; the transport bar below the picture
  // reads it. Before this existed the clip looped forever with no way to stop it.
  final InlinePlayerController _playerCtrl = InlinePlayerController();
  bool _showTuning = false;

  // Live progress & metrics
  String _videoProfile = 'fast';
  bool _running = false;
  int _frame = 0;
  int _totalFrames = 0;
  double _progress = 0.0;
  // One object owns avg/min/max/median. They used to be three loose fields fed from two
  // different measurements, which is why min and avg could cross. See lib/models/frame_stats.dart.
  final FrameStats _stats = FrameStats();

  /// Wall clock for the whole job: pressed → finished. Always visible in RenderClockBar, so
  /// the time is readable before a job starts, while it runs, and after it ends.
  final Stopwatch _renderClock = Stopwatch();
  Duration? _lastRenderDuration;
  double get _avgMs => _stats.avgDisplayed;
  double get _minMs => _stats.min;
  double get _maxMs => _stats.max;
  double _sumDetectMs = 0.0;
  double _sumEncodeMs = 0.0;
  int _timedFrames = 0;
  // Frames on which a neural patch actually ran. Stage averages must divide by THIS, not by
  // _timedFrames: the reuse frames contribute ~0 ms of swap work, so dividing patch time by
  // all frames produced "Swap 1891 ms" inside a 1597 ms frame - an impossible number that
  // made the real per-patch cost unreadable for months.
  int _patchFrames = 0;
  double _sumSwapMsAll = 0.0;
  double _fpsOut = 0.0;
  double _etaSec = 0.0;
  double _detectMs = 0.0;
  double _swapMs = 0.0;
  double _encodeMs = 0.0;
  double _keyframeRatio = 0.0;
  String _logicTag = 'Idle';
  double? _baseMatchPct;
  double? _swapMatchPct;
  String? _statusMsg;
  bool _savedPartialFlag = false;
  Map<String, dynamic>? _lastVideoMeta;

  void _applyVideoProfile(String profile) {
    if (_running) return;
    setState(() {
      _videoProfile = profile;
      // The reuse limit exists to save work, not to set quality. Build 60-era values were
      // overtuned upward; capped back at 6 here so a profile cannot quietly pick a value the
      // slider itself warns about.
      _keyframeInterval = switch (profile) {
        'fast' => 5,
        'balanced' => 2,
        _ => 1,
      };
      _temporalOccReuse = false;
    });
  }

  void _manualVideoSetting(VoidCallback update) {
    setState(() {
      update();
      _videoProfile = 'custom';
    });
  }

  void applyReuseRecipe(Map<String, dynamic> meta) {
    final s = meta['settings'] is Map
        ? (meta['settings'] as Map)
        : const <dynamic, dynamic>{};
    if (!mounted) return;
    setState(() {
      _videoProfile = 'custom';
      _mode = 'adaptive_neural';
      _maxResolution = (s['maxResolution'] as num?)?.toInt() ?? _maxResolution;
      _fpsCap = (s['fpsCap'] as num?)?.toInt() ?? _fpsCap;
      // Old recipes saved before the cap can carry a larger value; pull it back to 6.
      _keyframeInterval =
          ((s['keyframeInterval'] as num?)?.toInt() ?? _keyframeInterval)
              .clamp(1, 6)
              .toInt();
      final fmt = s['exportFormat']?.toString();
      if (fmt == 'mp4' || fmt == 'hevc' || fmt == 'gif') _exportFormat = fmt!;
      _dualFaceMode = s['dualFaceMode']?.toString() ?? _dualFaceMode;
      _morphCurve = s['morphCurve']?.toString() ?? _morphCurve;
      _hdRestore256 = s['hdRestore256'] == true;
      _keepOcclusion = s['keepOcclusion'] == true;
      _temporalOccReuse = s['temporalOccReuse'] != false;
      _fast4TapShader = s['fast4TapShader'] != false;
      _identityReLock = s['identityReLock'] != false;
      _identityBlend =
          (s['identityBlend'] as num?)?.toDouble() ?? _identityBlend;
      _skinMatch = (s['skinMatch'] as num?)?.toDouble() ?? _skinMatch;
      _relight = (s['relight'] as num?)?.toDouble() ?? _relight;
      _feather = (s['feather'] as num?)?.toDouble() ?? _feather;
      _antiMosaic = (s['antiMosaic'] as num?)?.toDouble() ?? _antiMosaic;
      _maskExpand = (s['maskExpand'] as num?)?.toDouble() ?? _maskExpand;
      _showEngine = true;
    _previewMode = 'Before';
      _showTuning = true;
      _statusMsg = 'Loaded settings from video generation recipe';
    });
  }

  @override
  void initState() {
    super.initState();
    _mode = 'adaptive_neural';
    // A new render starts on Fast. It may reuse a face patch for up to five frames.
    _keyframeInterval = 5;
    _maxResolution = widget.settings.defaultVideoResolution;
    _fpsCap = widget.settings.defaultVideoFpsCap;
    _livePreview = widget.settings.defaultVideoLivePreview;
    _showMetrics = widget.settings.defaultVideoShowMetrics;
    _faceRecMetric = widget.settings.defaultVideoFaceRecMetric;
    _keepPartialOnCancel = widget.settings.autoSavePartialVideo;
    _identityBlend = widget.settings.defaultIdentityBlend;
    _skinMatch = widget.settings.defaultSkinMatch;
    _relight = widget.settings.defaultRelight;
    _feather = widget.settings.defaultFeather;
    _antiMosaic = widget.settings.defaultAntiMosaic;
    _maskExpand = widget.settings.defaultMaskExpand;
    _exportFormat = widget.settings.videoCodec == 'hevc' ? 'hevc' : 'mp4';

    _sub = EngineBridge.videoEvents().listen((ev) {
      if (!mounted) return;
      final st = ev['status']?.toString() ?? '';
      setState(() {
        if (_livePreview) {
          if (ev['previewPath'] != null) {
            _livePreviewPath = ev['previewPath'].toString();
          }
          if (ev['sbsPaths'] is List) {
            final list = (ev['sbsPaths'] as List)
                .map((e) => e.toString())
                .toList();
            if (list.isNotEmpty) {
              _sbsPaths = list;
              if (_sbsLoopIdx >= _sbsPaths.length) _sbsLoopIdx = 0;
              _ensureSbsLoopTimer();
            }
          }
          if (ev['sbsPanes'] is List) {
            final panes = (ev['sbsPanes'] as List).map((e) => e.toString()).toList();
            if (panes.length == 2) _sbsPanes = panes;
          }
        } else {
          _stopSbsLoopTimer();
          _livePreviewPath = null;
          _sbsPaths = const [];
          _sbsPanes = const [];
        }
        if (st == 'running') {
          _running = true;
          _savedPartialFlag = false;
          _frame = (ev['frame'] as num?)?.toInt() ?? _frame;
          _totalFrames = (ev['totalFrames'] as num?)?.toInt() ?? _totalFrames;
          _progress = (ev['progress'] as num?)?.toDouble() ?? _progress;
          _stats.avgWall = (ev['avgMs'] as num?)?.toDouble() ?? _stats.avgWall;
          final lastMs = (ev['lastFrameMs'] as num?)?.toDouble();
          if (lastMs != null && lastMs > 0) {
            _stats.add(lastMs);
            _timedFrames++;
            _sumDetectMs += (ev['detectMs'] as num?)?.toDouble() ?? 0;
            _sumEncodeMs += (ev['encodeMs'] as num?)?.toDouble() ?? 0;
            // The engine reports swapMs > 0 only on frames that ran a patch (both the
            // keyframe and the reuse path set it from their own timer), so this is the honest
            // denominator for the swap average.
            if (((ev['swapMs'] as num?)?.toDouble() ?? 0) > 0.01) _patchFrames++;
            _sumSwapMsAll += (ev['swapMs'] as num?)?.toDouble() ?? 0;
          }
          _fpsOut = (ev['fps'] as num?)?.toDouble() ?? _fpsOut;
          _etaSec = (ev['etaSeconds'] as num?)?.toDouble() ?? _etaSec;
          _detectMs = (ev['detectMs'] as num?)?.toDouble() ?? _detectMs;
          _swapMs = (ev['swapMs'] as num?)?.toDouble() ?? _swapMs;
          _encodeMs = (ev['encodeMs'] as num?)?.toDouble() ?? _encodeMs;
          _keyframeRatio =
              (ev['keyframeRatio'] as num?)?.toDouble() ?? _keyframeRatio;
          if (ev['logic'] != null) _logicTag = ev['logic'].toString();
          if (ev['baseMatchPct'] != null)
            _baseMatchPct = (ev['baseMatchPct'] as num).toDouble();
          if (ev['swapMatchPct'] != null)
            _swapMatchPct = (ev['swapMatchPct'] as num).toDouble();
          _statusMsg = null;
        } else if (st == 'completed') {
          _renderClock.stop();
          _lastRenderDuration = _renderClock.elapsed;
          _running = false;
          _stopSbsLoopTimer();
          // Open on the playing side-by-side comparison. The owner's request for a finished
          // render was to compare the two moving clips, so that - not a still of the target -
          // is what should be on screen the moment the progress stops.
          _previewMode = 'Side by side';
          _savedPartialFlag = false;
          _progress = 1.0;
          _frame = (ev['frame'] as num?)?.toInt() ?? _frame;
          _totalFrames = (ev['totalFrames'] as num?)?.toInt() ?? _totalFrames;
          _stats.avgWall = (ev['avgMs'] as num?)?.toDouble() ?? _stats.avgWall;
          _fpsOut = (ev['fps'] as num?)?.toDouble() ?? _fpsOut;
          _keyframeRatio =
              (ev['keyframeRatio'] as num?)?.toDouble() ?? _keyframeRatio;
          final totalSec = (ev['totalSeconds'] as num?)?.toDouble() ?? 0.0;
          _outputPath = ev['outputPath']?.toString();
          if (ev['meta'] is Map) {
            _lastVideoMeta = Map<String, dynamic>.from(ev['meta'] as Map);
          }
          if (ev['baseMatchPct'] != null)
            _baseMatchPct = (ev['baseMatchPct'] as num).toDouble();
          if (ev['swapMatchPct'] != null)
            _swapMatchPct = (ev['swapMatchPct'] as num).toDouble();
          _statusMsg =
              'Saved to App Gallery in ${totalSec.toStringAsFixed(1)}s (${_avgMs.toStringAsFixed(0)} ms/f)';
          widget.onVaultUpdated();
        } else if (st == 'cancelled_saved') {
          _running = false;
          _stopSbsLoopTimer();
          _savedPartialFlag = true;
          _frame = (ev['frame'] as num?)?.toInt() ?? _frame;
          _stats.avgWall = (ev['avgMs'] as num?)?.toDouble() ?? _stats.avgWall;
          _keyframeRatio =
              (ev['keyframeRatio'] as num?)?.toDouble() ?? _keyframeRatio;
          _outputPath = ev['outputPath']?.toString();
          if (ev['meta'] is Map) {
            _lastVideoMeta = Map<String, dynamic>.from(ev['meta'] as Map);
          }
          _statusMsg =
              'Cancelled — partial video (${_frame}f) kept in App Gallery';
          widget.onVaultUpdated();
        } else if (st == 'cancelled') {
          _running = false;
          _stopSbsLoopTimer();
          _savedPartialFlag = false;
          _statusMsg = 'Video render cancelled';
        } else if (st == 'error') {
          _running = false;
          _stopSbsLoopTimer();
          _statusMsg = ev['error']?.toString() ?? 'Video render error';
        }
      });
    });

    refresh();
  }

  void _ensureSbsLoopTimer() {
    if (_sbsLoopTimer != null) return;
    _sbsLoopTimer = Timer.periodic(const Duration(milliseconds: 95), (_) {
      if (!mounted || !_running || !_livePreview || _sbsPaths.isEmpty) return;
      setState(() {
        _sbsLoopIdx = (_sbsLoopIdx + 1) % _sbsPaths.length;
      });
    });
  }

  void _stopSbsLoopTimer() {
    _sbsLoopTimer?.cancel();
    _sbsLoopTimer = null;
  }

  Future<void> refresh() async {
    final m = await EngineBridge.getVideoStatus();
    if (!mounted) return;
    _applyStatusMap(m);
  }

  void _applyStatusMap(Map<dynamic, dynamic> m) {
    final vid = m['video'] as Map<dynamic, dynamic>?;
    final rawSrcs = (m['videoSources'] as List<dynamic>? ?? const [])
        .map((e) => Map<String, dynamic>.from(e as Map))
        .toList();
    final rawSides = (m['videoSideSources'] as List<dynamic>? ?? const [])
        .map((e) => Map<String, dynamic>.from(e as Map))
        .toList();
    final rawClips = (m['extraClips'] as List<dynamic>? ?? const [])
        .map((e) => Map<String, dynamic>.from(e as Map))
        .toList();
    setState(() {
      _running = m['running'] == true;
      _videoSources = rawSrcs;
      _videoSideSources = rawSides;
      _extraClips = rawClips;
      _outputPath = m['outputPath']?.toString();
      if (vid != null) {
        _videoUri = vid['uri']?.toString();
        _vidW = (vid['width'] as num?)?.toInt() ?? 0;
        _vidH = (vid['height'] as num?)?.toInt() ?? 0;
        _durationMs = (vid['durationMs'] as num?)?.toInt() ?? 0;
        _vidFps = (vid['fps'] as num?)?.toDouble() ?? 30.0;
        _hasAudio = vid['hasAudio'] == true;
        _thumbPath = vid['thumbPath']?.toString();
        if (_trimEndMs == 0 || _trimEndMs > _durationMs) {
          _trimStartMs = 0;
          _trimEndMs = _durationMs;
        }
      } else {
        _videoUri = null;
        _vidW = 0;
        _vidH = 0;
        _durationMs = 0;
        _thumbPath = null;
        _scrubThumbPath = null;
        _waveformPeaks = const [];
      }
    });
    if (vid != null && _waveformPeaks.isEmpty) {
      EngineBridge.getVideoWaveform(72).then((peaks) {
        if (mounted && peaks.isNotEmpty) setState(() => _waveformPeaks = peaks);
      });
    }
  }

  @override
  void dispose() {
    _stopSbsLoopTimer();
    _sub?.cancel();
    _playerCtrl.dispose();
    super.dispose();
  }

  void _haptic() {
    HapticFeedback.selectionClick();
  }

  Future<void> _chooseFaceLock({bool add = false}) async {
    final choice = await showFaceLockPicker(
      context,
      source: 'video',
      durationMs: _durationMs,
      initialMs: _scrubMs,
    );
    if (choice == null || !mounted) return;
    setState(() {
      _addLock(choice, add: add);
    });
  }

  Widget _faceLockCard() {
    final cs = Theme.of(context).colorScheme;
    final locked = _lockKps != null;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(13),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(
                  locked ? Icons.lock_rounded : Icons.lock_open_rounded,
                  size: 18,
                  color: locked ? cs.primary : cs.onSurfaceVariant,
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    locked
                        ? _lockSummary()
                        : 'Face lock off: every face the engine finds may be swapped',
                    style: const TextStyle(fontWeight: FontWeight.w700),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 4),
            Text(
              'For a video with more than one person. Pick the person to keep; others are left untouched.',
              style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
            ),
            const SizedBox(height: 8),
            Row(
              children: [
                FilledButton.tonal(
                  onPressed: (_running || _videoUri == null || _durationMs <= 0)
                      ? null
                      : _chooseFaceLock,
                  child: Text(locked ? 'Change face' : 'Choose face'),
                ),
                if (locked && _locks.length < 3)
                  FilledButton.tonal(
                    onPressed: _running ? null : () => _chooseFaceLock(add: true),
                    child: const Text('Add face'),
                  ),
                if (locked)
                  TextButton(
                    onPressed: _running
                        ? null
                        : () => setState(() {
                              _locks = [];
                            }),
                    child: const Text('Turn off'),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _pickVideo() async {
    if (_running) return;
    final res = await EngineBridge.pickVideo();
    if (!mounted || res['cancelled'] == true) return;
    if (res['ready'] == true) {
      setState(() {
        _videoUri = res['uri']?.toString();
        _vidW = (res['width'] as num?)?.toInt() ?? 0;
        _vidH = (res['height'] as num?)?.toInt() ?? 0;
        _durationMs = (res['durationMs'] as num?)?.toInt() ?? 0;
        _vidFps = (res['fps'] as num?)?.toDouble() ?? 30.0;
        _hasAudio = res['hasAudio'] == true;
        _thumbPath = res['thumbPath']?.toString();
        _scrubThumbPath = null;
        _locks = [];
        _trimStartMs = 0;
        _trimEndMs = _durationMs;
        _scrubMs = 0;
        _cutSegments.clear();
        _freezeAtMs = -1;
        _livePreviewPath = null;
        _outputPath = null;
        _savedPartialFlag = false;
        _progress = 0.0;
        _statusMsg = null;
        _waveformPeaks = const [];
      });
      EngineBridge.getVideoWaveform(72).then((peaks) {
        if (mounted && peaks.isNotEmpty) setState(() => _waveformPeaks = peaks);
      });
    } else {
      setState(
        () =>
            _statusMsg = res['error']?.toString() ?? 'Could not inspect video',
      );
    }
  }

  Future<void> _clearVideo() async {
    if (_running) return;
    final m = await EngineBridge.clearVideo();
    if (!mounted) return;
    _locks = [];
    _applyStatusMap(m);
    setState(() {
      _outputPath = null;
      _livePreviewPath = null;
      _cutSegments.clear();
      _freezeAtMs = -1;
      _statusMsg = null;
    });
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(
        SnackBar(
          duration: const Duration(seconds: 5),
          content: const Text('Video cleared'),
          action: SnackBarAction(
            label: 'UNDO',
            onPressed: () async {
              final restored = await EngineBridge.undoClearVideo();
              if (!mounted) return;
              _applyStatusMap(restored);
            },
          ),
        ),
      );
  }

  Future<void> _scrubPreview(int timeMs) async {
    setState(() => _scrubMs = timeMs);
    final p = await EngineBridge.extractVideoFrameThumb(timeMs);
    if (!mounted || p == null) return;
    setState(() => _scrubThumbPath = p);
  }

  Future<void> _stepFrame(int deltaFrames) async {
    if (_running || _durationMs <= 0) return;
    _haptic();
    final stepMs = (1000.0 / (_vidFps > 1 ? _vidFps : 30.0)).round().clamp(
      16,
      100,
    );
    final nextMs = (_scrubMs + deltaFrames * stepMs).clamp(0, _durationMs);
    await _scrubPreview(nextMs);
  }

  Future<void> _sendFrameToStudio() async {
    if (_running || _durationMs <= 0) return;
    _haptic();
    final res = await EngineBridge.sendVideoFrameToStudio(_scrubMs);
    if (!mounted) return;
    if (res['ok'] == true && res['snapshot'] is Map) {
      final snap = StudioSnapshot.fromMap(res['snapshot'] as Map);
      widget.onSendFrameToStudio?.call(snap);
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('Frame @ ${_fmtDur(_scrubMs)} sent to Photo Studio'),
        ),
      );
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(res['error']?.toString() ?? 'Could not extract frame'),
        ),
      );
    }
  }

  Future<void> _addExtraClip() async {
    if (_running) return;
    final res = await EngineBridge.addExtraVideoClip();
    if (!mounted || res['cancelled'] == true) return;
    if (res['ready'] == true && res['extraClips'] is List) {
      setState(() {
        _extraClips = (res['extraClips'] as List)
            .map((e) => Map<String, dynamic>.from(e as Map))
            .toList();
      });
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(res['error']?.toString() ?? 'Could not add extra clip'),
        ),
      );
    }
  }

  Future<void> _clearExtraClips() async {
    if (_running) return;
    final res = await EngineBridge.clearExtraVideoClips();
    if (!mounted) return;
    setState(() {
      _extraClips = (res['extraClips'] as List? ?? const [])
          .map((e) => Map<String, dynamic>.from(e as Map))
          .toList();
    });
  }

  Future<void> _pickSources({bool replace = false}) async {
    if (_running) return;
    final res = await EngineBridge.pickVideoSources(
      multiple: true,
      replace: replace,
    );
    if (!mounted || res['cancelled'] == true) return;
    _applyStatusMap(res);
  }

  Future<void> _pickSideSources() async {
    if (_running) return;
    final res = await EngineBridge.pickVideoSideSources();
    if (!mounted || res['cancelled'] == true) return;
    if (res['error'] != null) {
      setState(() => _statusMsg = res['error'].toString());
      return;
    }
    _applyStatusMap(res);
  }

  Future<void> _startSwap({bool snippet2s = false}) async {
    if (_running) return;
    _haptic();
    _stopSbsLoopTimer();
    setState(() {
      _running = true; // Show preparation immediately while lazy sessions load.
      _outputPath = null;
      _lastVideoMeta = null;
      _livePreviewPath = null;
      _sbsPaths = const [];
      _sbsPanes = const [];
      _sbsLoopIdx = 0;
      _savedPartialFlag = false;
      _progress = 0.0;
      _frame = 0;
      // Reset the frame-spread and stage counters so a second render is not polluted by the
      // first one's numbers. This is the only path that starts a render.
      _stats.reset();
      _renderClock
        ..reset()
        ..start();
      _sumDetectMs = 0.0;
      _sumSwapMsAll = 0.0;
      _patchFrames = 0;
      _sumEncodeMs = 0.0;
      _timedFrames = 0;
      _keyframeRatio = 0.0;
      _baseMatchPct = null;
      _swapMatchPct = null;
      _statusMsg = snippet2s
          ? 'Rendering 2s fast preview snippet...'
          : 'Starting video swap pipeline...';
    });
    final cutJson = _cutSegments.isEmpty
        ? ''
        : jsonEncode(
            _cutSegments.map((c) => {'startMs': c.$1, 'endMs': c.$2}).toList(),
          );

    final res = await EngineBridge.startVideoSwap(
      mode: _mode,
      lockFaceKps: _lockKps,
      lockFaceEmbedding: _lockEmb,
      lockFaceEmbeddings: _lockEmbs.isEmpty ? null : _lockEmbs,
      videoSwapper: _videoSwapper == 'inherit' ? null : _videoSwapper,
      videoMasker: _videoMasker == 'inherit' ? null : _videoMasker,
      videoRestorer: _videoRestorer == 'inherit' ? null : _videoRestorer,
      keyframeInterval: _keyframeInterval,
      maxResolution: _maxResolution,
      fpsCap: _fpsCap,
      trimStartMs: _trimStartMs,
      trimEndMs: _trimEndMs,
      keepOcclusion: _keepOcclusion,
      hdRestore256: _hdRestore256,
      livePreview: _livePreview,
      showMetrics: _showMetrics,
      faceRecMetric: _faceRecMetric,
      keepPartialOnCancel: _keepPartialOnCancel,
      identityBlend: _identityBlend,
      skinMatch: _skinMatch,
      relight: _relight,
      feather: _feather,
      antiMosaic: _antiMosaic,
      editorOnlyNoSwap: false,
      previewSnippet2s: snippet2s,
      speed: 1.0,
      speedRampCurve: 'flat',
      cutSegmentsJson: cutJson,
      freezeAtMs: _freezeAtMs,
      freezeHoldMs: _freezeAtMs >= 0 ? _freezeHoldMs : 0,
      dualFaceMode: _dualFaceMode,
      morphCurve: _morphCurve,
      exportFormat: _exportFormat,
      maskExpand: _maskExpand,
      temporalOccReuse: _temporalOccReuse,
      fast4TapShader: _fast4TapShader,
      // Legacy recipes may contain effects; the simplified tab always keeps
      // the original audio at normal speed and does not mix or process it.
      origAudioVol: 1.0,
      autoDucking: false,
      identityReLock: _identityReLock,
    );
    if (!mounted) return;
    if (res['ok'] != true) {
      // The native gate (RevisionScrubmer) refuses a stale build with STALE_BUILD. Showing its
      // sentence verbatim is the point: an artifact whose revision marker is missing must be
      // impossible to mistake for a render that did nothing, which is how builds 109 and 110
      // were both wasted.
      final err = res['error']?.toString() ?? '';
      final stale =
          res['code']?.toString() == 'STALE_BUILD' ||
          err.toLowerCase().contains('stale');
      setState(() {
        _running = false;
        _statusMsg = stale ? err : (err.isEmpty ? 'Failed to start' : err);
      });
      if (stale) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            duration: const Duration(seconds: 10),
            content: Text(
              err.isEmpty ? 'Stale build — install the current APK.' : err,
            ),
          ),
        );
      }
    }
  }

  Future<void> _playOutput() async {
    final res = await EngineBridge.playOutputVideo();
    if (!mounted) return;
    if (res['ok'] != true) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(res['error']?.toString() ?? 'Could not open player'),
        ),
      );
    }
  }

  String _fmtDur(int ms) {
    final s = (ms / 1000.0).clamp(0.0, 36000.0);
    if (s < 60) return '${s.toStringAsFixed(1)}s';
    final m = s ~/ 60;
    final rem = (s % 60).round();
    return '${m}m ${rem}s';
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final hasVideo = _vidW > 0 && _vidH > 0;
    final hasVideoSrc = _videoSources.any((s) => s['ready'] == true);
    final hasStudioSrc = widget.studio.srcReady;
    final hasAnySource = hasVideoSrc || hasStudioSrc;
    final canRender = hasVideo && hasAnySource;

    // Build 114. The ring used to be filtered by `existsSync()` here, which threw away every
    // frame whose write had not landed yet - and because the newest entry was usually the one
    // still being written, the panes kept showing the previous picture. That is the "frozen
    // preview" report. The native side now publishes a path only after its file is written, and
    // `Image.file` with `gaplessPlayback` already holds the old frame until the new one decodes,
    // so the existence check is only meaningful for the fallbacks below.
    final activeSbsFile = (_running && _livePreview && _sbsPaths.isNotEmpty)
        ? _sbsPaths[_sbsLoopIdx.clamp(0, _sbsPaths.length - 1)]
        : null;
    final previewFile =
        activeSbsFile != null
        ? activeSbsFile
        : (_livePreview && _livePreviewPath != null)
        ? _livePreviewPath
        : (_scrubThumbPath != null && File(_scrubThumbPath!).existsSync()
              ? _scrubThumbPath
              : (_thumbPath != null && File(_thumbPath!).existsSync()
                    ? _thumbPath
                    : null));
    final hasOutput = _outputPath != null && File(_outputPath!).existsSync();

    return Scaffold(
      appBar: AppBar(
        title: const Text('Video Studio & Swap'),
        actions: [
          if (hasVideo) ...[
            Padding(
              padding: const EdgeInsets.only(right: 4),
              child: Center(
                child: Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 10,
                    vertical: 5,
                  ),
                  decoration: BoxDecoration(
                    // primaryContainer rather than a hand-mixed alpha of primary: the container
                    // role is the one Material 3 defines for a chip, and it carries the
                    // matching on-colour so contrast is guaranteed for any accent.
                    color: cs.primaryContainer,
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text(
                    '${_vidW}×$_vidH · ${_fmtDur(_trimEndMs - _trimStartMs)}',
                    style: TextStyle(
                      fontSize: 11.5,
                      height: 1.25,
                      letterSpacing: 0.1,
                      fontWeight: FontWeight.w700,
                      color: cs.onPrimaryContainer,
                    ),
                  ),
                ),
              ),
            ),
            IconButton(
              tooltip: 'Clear Video',
              onPressed: _running ? null : _clearVideo,
              icon: const Icon(Icons.close_rounded),
            ),
          ],
        ],
      ),
      // Build 114. The tab was one long scrolling column: the preview scrolled away the moment
      // you went looking for a slider, and the "Preview" card below it was a scrub still that
      // showed nothing during a render. Both are gone.
      //
      // What is here now, and why it is not 1.1.0.28 again: one preview pinned at the top, then a
      // tap-only section bar over panels that all stay mounted. The 1.1.0.28 attempt used a
      // swipeable page switcher and was reverted in .29c; this has no swipe gesture at all, and
      // SectionPanels uses IndexedStack rather than a PageView so the native video surfaces are
      // never disposed by a section change.
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(14, 4, 14, 0),
            child: ConstrainedBox(
              constraints: BoxConstraints(
                // The clip decides the shape; the cap stops a portrait 720x1280 clip from
                // taking the whole screen and pushing the sections out of reach.
                // Build 124: the picture is 30% of the screen; this allows the controls below it.
                maxHeight: MediaQuery.sizeOf(context).height * 0.30 + 300,
              ),
              child: _previewCard(hasOutput, previewFile),
            ),
          ),
          Expanded(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(14, 2, 14, 0),
              child: SectionPanels(
                titles: const ['Engine', 'Quality', 'Faces', 'Trim', 'Status'],
                panels: [
                  _qualitySection(engineOnly: true),
                  _qualitySection(engineOnly: false),
                  _sourceSection(),
                  _trimSection(),
                  _showStatusSection
                      ? _statusSection()
                      : Padding(
                          padding: const EdgeInsets.symmetric(vertical: 18),
                          child: Text(
                            'No render yet. Counts and timings appear here after one runs.',
                            style: TextStyle(
                              fontSize: 12,
                              color: Theme.of(context).colorScheme.onSurfaceVariant,
                            ),
                          ),
                        ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),
          Padding(
            padding: const EdgeInsets.fromLTRB(14, 0, 14, 8),
            child: _renderFooter(canRender, hasOutput),
          ),
        ],
      ),
    );
  }

  /// The one thing that should never need scrolling to find.
  Widget _renderFooter(bool canRender, bool hasOutput) {
    return Row(
      children: [
        Expanded(
          child: FilledButton.icon(
            onPressed: _running
                ? EngineBridge.cancelVideoSwap
                : (canRender ? () => _startSwap() : null),
            icon: _running
                ? const SizedBox(
                    width: 16,
                    height: 16,
                    child: CircularProgressIndicator(strokeWidth: 2),
                  )
                : const Icon(Icons.play_circle_fill_rounded),
            label: Text(
              _running ? 'Cancel & Keep Partial' : 'Render Video Swap',
            ),
          ),
        ),
        if (_running) ...[
          const SizedBox(width: 8),
          Text(
            '$_frame/$_totalFrames',
            style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w700),
          ),
        ] else if (hasOutput) ...[
          const SizedBox(width: 8),
          IconButton.filledTonal(
            tooltip: 'Open result',
            onPressed: _playOutput,
            icon: const Icon(Icons.open_in_new_rounded, size: 19),
          ),
        ],
      ],
    );
  }

  /// Build 110d: the no-clip card deliberately does NOT use SideBySideViewer.
  ///
  /// It used to, with `comparable: false`, which still draws the BEFORE / RENDERING headers, the
  /// splitter and the zoom controls over an empty box - a second, fake side-by-side preview
  /// stacked under the real one on the Preview page. With no clip there is nothing to compare, so
  /// the honest widget is a plain black panel with the picker in it. The whole of this build: the
  /// duplicate disappears because the second card stops existing.
  Widget _emptyPreviewCard(ColorScheme cs) {
    return AspectRatio(
      aspectRatio: 16 / 10,
      child: Container(
        decoration: BoxDecoration(
          color: Colors.black,
          borderRadius: BorderRadius.circular(12),
        ),
        child: InkWell(
          onTap: _running ? null : _pickVideo,
          borderRadius: BorderRadius.circular(12),
          child: Center(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Container(
                  padding: const EdgeInsets.all(16),
                  decoration: BoxDecoration(
                    color: cs.primary.withValues(alpha: 0.14),
                    shape: BoxShape.circle,
                  ),
                  child: Icon(
                    Icons.video_library_rounded,
                    size: 34,
                    color: cs.primary,
                  ),
                ),
                const SizedBox(height: 12),
                const Text(
                  'Tap to pick a target video',
                  style: TextStyle(
                    fontSize: 15,
                    fontWeight: FontWeight.w800,
                    color: Colors.white,
                  ),
                ),
                const SizedBox(height: 4),
                Text(
                  'Face swap · MP4 / HEVC / GIF',
                  style: TextStyle(
                    fontSize: 12,
                    color: Colors.white.withValues(alpha: 0.7),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  /// The preview card: one shared side-by-side viewer at the top of the scrolling column.
  ///
  /// Replaces the old inline Stack of ephemeral image files with a still-playing player branch,
  /// which is why the "Before"/"After" framing never matched the V2 tab or the Gallery. Both
  /// panes here are the same size, fitted the same way, and zoomed together.
  /// The status line pinned to the bottom of the preview, plus Play once there is an export.
  ///
  /// Build 119 pulled this out of the viewer call so the rendering state and the idle state draw
  /// the identical strip. They were inline in one call before, which is part of why the two states
  /// drifted apart in the first place.
  Widget _previewStatusOverlay(bool hasOutput) {
    // Build 121: real transport controls. The clip used to loop forever with no way to stop it -
    // the only control was a tap on the picture that opened the external player for the finished
    // output. Now the bar drives the before-pane player through [InlinePlayerController].
    return Padding(
      padding: const EdgeInsets.fromLTRB(8, 0, 8, 8),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          AnimatedBuilder(
            animation: _playerCtrl,
            builder: (context, _) => VideoTransportBar(
              ready: _playerCtrl.ready,
              playing: _playerCtrl.playing,
              muted: _playerCtrl.muted,
              positionMs: _playerCtrl.positionMs,
              durationMs: _playerCtrl.durationMs,
              onTogglePlay: _playerCtrl.togglePlay,
              onToggleMute: _playerCtrl.toggleMute,
              onSkip: _playerCtrl.skip,
              onSeek: (ms) => _playerCtrl.publish(positionMs: ms),
              onSeekEnd: _playerCtrl.seek,
            ),
          ),
          Row(
        children: [
          Expanded(
            child: Text(
              _running
                  ? (_livePreview
                        ? 'Live $_frame/$_totalFrames · ${_avgMs.toStringAsFixed(0)} ms/frame'
                        : 'Preview paused · $_frame/$_totalFrames')
                  : (hasOutput
                        ? (_savedPartialFlag ? 'Partial output saved' : 'Export ready · ${_exportFormat.toUpperCase()}')
                        : '${_vidFps.toStringAsFixed(0)} fps · ${_hasAudio ? 'with audio' : 'silent'}'),
              style: const TextStyle(
                color: Colors.white,
                fontSize: 11,
                fontWeight: FontWeight.w700,
              ),
              overflow: TextOverflow.ellipsis,
            ),
          ),
          if (hasOutput && !_running)
            FilledButton.tonalIcon(
              onPressed: _playOutput,
              icon: const Icon(Icons.play_arrow_rounded, size: 17),
              label: const Text('Play'),
              style: FilledButton.styleFrom(visualDensity: VisualDensity.compact),
            ),
        ],
          ),
        ],
      ),
    );
  }

  Widget _previewCard(bool hasOutput, String? previewFile) {
    final cs = Theme.of(context).colorScheme;
    assert(cs.brightness == cs.brightness);
    final hasVideo = _vidW > 0 && _vidH > 0;
    // During a live render the swapped side is a sequence of stills; after it, the real file.
    final afterPath = hasOutput ? _outputPath : previewFile;
    // A content:// uri is not a file path and Image.file cannot read it, so the before pane fell
    // back to its hourglass even though the clip was loaded fine. The still the picker already
    // made (_thumbPath) is a real file and is the correct "before" picture; build 110d uses it.
    final beforePath = _videoUri != null && !_videoUri!.startsWith('content://')
        ? _videoUri
        : (_thumbPath != null && File(_thumbPath!).existsSync()
              ? _thumbPath
              : null);

    if (!hasVideo) {
      return _emptyPreviewCard(cs);
    }

    // Build 119. The preview has exactly three states, and the first two are one pane wide.
    //
    //   rendering: ONE pane holding the live pair - left the target, right the frame being
    //              rendered - with the viewer drawing the divider. No second pane, no second
    //              player, so nothing is duplicated and no picture is squeezed to a quarter.
    //   finished:  one pane holding both clips PLAYING side by side (V2's player), because the
    //              owner's ask was "after rendering we can play the video side by side to compare".
    //   idle:      one pane holding the clip alone, playing.
    //
    // Before this the rendering state drew a live before player beside a still of the engine's
    // stitched mosaic, and that mosaic already contained a before - two befores, one squeezed
    // pair. The empty Engine section in build 118 came from the same kind of drift; this widget
    // is now explicit about which of the three it is instead of deriving it from four flags.
    final livePanes = _running && _livePreview && _sbsPanes.length == 2;
    final showPlayingComparison = hasOutput && !_running && _previewMode == 'Side by side';

    // One widget for every state, so the three cannot drift apart again.
    //
    //   rendering: one pane, the live pair split by the viewer's own divider. Each pane gets one
    //              half of the frame, at full pane width. The engine used to hand over the
    //              stitched mosaic instead, which this tab then drew as the *after* pane - so the
    //              screen showed a live before next to a still that also contained a before, and
    //              each real picture was only a quarter of the width. That is the crowded preview
    //              the owner circled.
    //   finished:  the same single pane, but handed to V2's player so BOTH clips play and stay
    //              seeked together. "After rendering we can play the video side by side to
    //              compare" cannot be answered by a pair of stills.
    //   idle:      the clip alone, playing, looped.
    final playingPair = showPlayingComparison && _videoUri != null && _outputPath != null;

    // Build 120. The preview must fit inside its 36%-of-screen cap, including everything it
    // stacks: the picture, a transport bar, the sync caption, the mode chips and the clip line.
    //
    // What went wrong in 119: the player, the caption and the chips were all added to a
    // `mainAxisSize: min` Column inside a `ConstrainedBox(maxHeight: 36%)`. The column kept
    // growing past the cap, and its later children - the "Clip 14.5s" row - painted outside the
    // box, underneath the section tab bar. The owner's screenshot shows "Status" sitting on top of
    // "Clip 14.5s". That is an overflow, not a z-order bug: the text was never given room.
    //
    // The fix is to let the picture absorb whatever height is left and to drop the least useful
    // row when there is none. The clip/Change row is the one to lose - "Change" also exists on the
    // Engine panel, so nothing becomes unreachable.
    // Build 120. The preview must fit inside its 36%-of-screen cap, including everything it
    // stacks: the picture, a transport bar, the sync caption, the mode chips and the clip line.
    //
    // What went wrong in 119: the player, the caption and the chips were added to a
    // `mainAxisSize: min` Column inside a `ConstrainedBox(maxHeight: 36%)`. The column grew past
    // the cap and its last child - the "Clip 14.5s" row - painted outside the box, underneath the
    // section tab bar. The owner's screenshot shows "Status" on top of "Clip 14.5s". That is an
    // overflow, not a z-order bug: the text was never given room.
    //
    // Fix: the picture absorbs the leftover height and every row is laid out first, so nothing
    // can be pushed out of the box. If the box is too short for everything, the clip row goes -
    // "Change" also lives on the Engine panel, so nothing becomes unreachable.
    final picture = playingPair
        ? V2VideoPlayer(
            key: ValueKey('done-$_outputPath'),
            input: _videoUri!,
            output: _outputPath,
            // Open on the comparison the owner asked for: both clips playing, side by side.
            initialMode: _previewMode,
            // This tab owns the mode, so its chips are the only chips: the player would otherwise
            // draw a second set directly above them.
            showChips: false,
            onModeChanged: (m) => setState(() => _previewMode = m),
          )
        : SideBySideViewer(
            previewMode: _running ? 'Side by side' : _previewMode,
            // Only a real live pair is two crops of one split frame. The fallback before the
            // first live frame (a thumbnail plus the engine's mosaic) is two ordinary pictures,
            // and cropping those would cut the face out of the picture being judged.
            panesAreFramedHalves: _running && livePanes,
            beforePath: livePanes ? _sbsPanes[0] : beforePath,
            afterPath: livePanes ? _sbsPanes[1] : afterPath,
            // While rendering the left half is a still of the target, not a player: a still and a
            // still can be trusted to be the same frame. The player returns on the idle path.
            beforeVideoSource: _running ? null : _videoUri,
            beforeVideoStartMs: _trimStartMs,
            beforeLabel: 'Before',
            afterLabel: hasOutput ? 'After' : 'Rendering',
            playerController: _playerCtrl,
            // Build 122: transport and status sit under the picture (V2 layout), not over it.
            overlay: null,
          );

    // Build 125: the whole preview block (mode chips, picture, transport bar, sync caption) is one
    // box that is exactly 30% of the screen. The clip row sits below it, outside the 30%, so
    // "Change" and "Remove clip" stay reachable.
    final blockH = MediaQuery.sizeOf(context).height * 0.30;
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        SizedBox(
          height: blockH,
          child: Column(
            children: [
              // Before / After / Side by side, only when there is a finished result to choose between.
              if (hasOutput && !_running)
                Padding(
                  padding: const EdgeInsets.only(top: 4),
                  child: Wrap(
                    spacing: 6,
                    children: [
                      for (final mode in const ['Before', 'After', 'Side by side'])
                        ChoiceChip(
                          label: Text(mode, style: const TextStyle(fontSize: 11.5)),
                          selected: _previewMode == mode,
                          visualDensity: VisualDensity.compact,
                          onSelected: (_) => setState(() => _previewMode = mode),
                        ),
                    ],
                  ),
                ),
              Expanded(child: picture),
              if (!playingPair) _previewStatusOverlay(hasOutput),
              if (!playingPair && hasOutput && !_running && _previewMode == 'Side by side')
                const Padding(
                  padding: EdgeInsets.only(top: 2),
                  child: Text(
                    'Approximate sync; before audio only. Not a live render preview.',
                    style: TextStyle(fontSize: 11),
                  ),
                ),
            ],
          ),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(2, 4, 2, 0),
          child: Row(
            children: [
              Flexible(
                child: Text(
                  'Clip ${_fmtDur(_durationMs)} · using ${_fmtDur(_trimEndMs - _trimStartMs)}',
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(
                    fontSize: 11.5,
                    color: cs.onSurfaceVariant,
                    fontWeight: FontWeight.w600,
                  ),
                ),
              ),
              const Spacer(),
              TextButton.icon(
                onPressed: _running ? null : _pickVideo,
                icon: const Icon(Icons.swap_horiz_rounded, size: 16),
                label: const Text('Change'),
                style: TextButton.styleFrom(visualDensity: VisualDensity.compact),
              ),
              TextButton.icon(
                onPressed: _running ? null : _clearVideo,
                icon: const Icon(Icons.delete_outline_rounded, size: 16),
                label: const Text('Remove clip'),
                style: TextButton.styleFrom(visualDensity: VisualDensity.compact),
              ),
            ],
          ),
        ),
      ],
    );
  }

  /// Status is a report, so it is only offered when there is something to report: a render
  /// running, a render that just finished (the numbers lag by a frame or two), or a message.
  /// Offering an empty report page is how "Progress" and "Status" became two pages asking the
  /// same question with neither of them answering it.
  bool get _showStatusSection =>
      _running || _statusMsg != null || (_outputPath != null);

  static const List<List<String>> _videoProfiles = [
    ['fast', 'Fast'],
    ['balanced', 'Balanced'],
    ['quality', 'Quality'],
  ];

  String _profileHint() {
    if (_videoProfile == 'fast') {
      return 'Reuses a face for up to 5 frames. Faster, but errors show more.';
    }
    if (_videoProfile == 'balanced') {
      return 'Reuses a face for up to 2 frames. A middle ground.';
    }
    if (_videoProfile == 'quality') {
      return 'Finds the face every frame. Slower, usually cleaner.';
    }
    return 'Your own settings or a saved recipe are in use.';
  }

  List<Widget> _profileControls(ColorScheme cs) {
    final chips = <Widget>[];
    for (final p in _videoProfiles) {
      chips.add(
        ChoiceChip(
          label: Text(p[1]),
          selected: _videoProfile == p[0],
          onSelected: _running ? null : (_) => _applyVideoProfile(p[0]),
        ),
      );
    }
    if (_videoProfile == 'custom') {
      chips.add(const Chip(label: Text('Custom')));
    }
    return [
      Wrap(spacing: 8, runSpacing: 6, children: chips),
      const SizedBox(height: 4),
      Text(
        _profileHint(),
        style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
      ),
      const SizedBox(height: 4),
      const Text(
        'Profiles do not change resolution, frame rate or models. Tracking can still miss.',
        style: TextStyle(fontSize: 11),
      ),
    ];
  }

  /// Build 120. Two genuinely different panels.
  ///
  /// `engineOnly` is vestigial and should be read as "engine panel" - it is kept so the two call
  /// sites do not move. What broke: BOTH branches returned `_engineCard(cs)`, so the Engine tab
  /// and the Quality tab drew the same card. The owner spotted it immediately and called it
  /// copy-paste; it was the same widget instance tree, twice.
  Widget _qualitySection({required bool engineOnly}) {
    final cs = Theme.of(context).colorScheme;
    if (!engineOnly) {
      // Quality: blending, then export.
      return Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          _blendCard(cs),
          const SizedBox(height: 10),
          _exportCard(),
        ],
      );
    }
    // Engine: profiles, resolution, tracking, strictness. No blend sliders.
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [_engineCard(cs)],
    );
  }


  /// Build 114. The blend / mask / anti-mosaic card and its switches, moved onto the Quality
  /// panel. Same widgets, same handlers - only the panel that draws them changed.
  /// Build 117. This used to be split in two, and the engine half was left as an empty Column:
  /// the Engine section drew NOTHING and the pinned footer filled the screen, which is the blank
  /// screenshot the owner sent. The two halves are one card here - profiles, tracking and strict
  /// quality, then a divider, then blend/mask-expand/anti-mosaic - so one builder is correct.
  Widget _engineCard(ColorScheme cs) {
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        Card(
          child: Padding(
            padding: const EdgeInsets.all(14),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                InkWell(
                  onTap: () => setState(() => _showEngine = !_showEngine),
                  child: Row(
                    children: [
                      Icon(Icons.memory_rounded, size: 17, color: cs.primary),
                      const SizedBox(width: 8),
                      // Wrapped in Expanded: the title is longer than a narrow card can hold, and
                      // a bare Text next to a Spacer overflows instead of wrapping. This was
                      // invisible while the card lived on a paged, narrower section.
                      const Expanded(
                        child: Text(
                          'Swap Engine, Resolution & Tracking',
                          style: TextStyle(
                            fontSize: 13.5,
                            fontWeight: FontWeight.w800,
                          ),
                        ),
                      ),
                      Icon(
                        _showEngine
                            ? Icons.expand_less_rounded
                            : Icons.expand_more_rounded,
                      ),
                    ],
                  ),
                ),
                // Profiles set the same three knobs as the controls below them, so they open
                // together instead of living on a different page.
                const SizedBox(height: 8),
                ..._profileControls(cs),
                if (_showEngine) ...[
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Icon(
                        widget.coreModelsReady
                            ? Icons.verified_rounded
                            : Icons.warning_amber_rounded,
                        size: 16,
                        color: widget.coreModelsReady ? cs.primary : cs.error,
                      ),
                      const SizedBox(width: 6),
                      Text(
                        widget.coreModelsReady
                            ? 'Adaptive Neural Engine'
                            : 'Adaptive Neural (Install Core Models)',
                        style: TextStyle(
                          fontSize: 12.5,
                          fontWeight: FontWeight.w700,
                          color: widget.coreModelsReady ? cs.primary : cs.error,
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  OutlinedButton.icon(
                    onPressed: _running
                        ? null
                        : () => _manualVideoSetting(() {
                            _keyframeInterval = 1;
                            _temporalOccReuse = false;
                            _statusMsg = 'Strict quality settings applied for this render';
                          }),
                    icon: const Icon(Icons.high_quality_outlined),
                    label: const Text('Apply strict quality'),
                  ),
                  const Text(
                    'Single-face: finds the face every frame, no mask reuse. Slower, and can still miss.',
                    style: TextStyle(fontSize: 11.5),
                  ),
                  const SizedBox(height: 8),
                  Row(
                    children: [
                      const Expanded(
                        child: Text(
                          'Neural Patch Reuse Limit',
                          style: TextStyle(
                            fontSize: 13,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ),
                      Text(
                        '$_keyframeInterval ${_keyframeInterval == 1 ? 'frame' : 'frames'}',
                        style: TextStyle(
                          fontSize: 12,
                          fontWeight: FontWeight.w700,
                          color: cs.primary,
                        ),
                      ),
                    ],
                  ),
                  Slider(
                    value: _keyframeInterval.toDouble().clamp(1, 6),
                    min: 1,
                    max: 6,
                    divisions: 5,
                    onChanged: _running
                        ? null
                        : (v) => _manualVideoSetting(
                            () => _keyframeInterval = v.round(),
                          ),
                  ),
                  const Text(
                    'Single-face: 1 finds the face every frame. Higher reuses it. Other modes may differ.',
                    style: TextStyle(fontSize: 11.5),
                  ),
                  const Padding(
                    padding: EdgeInsets.only(top: 6),
                    child: Text(
                      'Capped at 6. A higher number reuses one face for longer: faster, but '
                      'it drifts, freezes the mouth or lags behind the head.',
                      style: TextStyle(fontSize: 11.5),
                    ),
                  ),
                  const SizedBox(height: 8),
                  const Text(
                    'Output Resolution & FPS Cap',
                    style: TextStyle(fontSize: 13, fontWeight: FontWeight.w700),
                  ),
                  const SizedBox(height: 8),
                  Wrap(
                    spacing: 8,
                    runSpacing: 6,
                    children: [
                      for (final r in [720, 1080, 1920])
                        ChoiceChip(
                          label: Text(r == 1920 ? 'Original' : '${r}p'),
                          selected: _maxResolution == r,
                          onSelected: _running
                              ? null
                              : (_) => _manualVideoSetting(
                                  () => _maxResolution = r,
                                ),
                        ),
                      for (final f in [15, 24, 0])
                        ChoiceChip(
                          label: Text(f == 0 ? 'Orig FPS' : '$f fps'),
                          selected: _fpsCap == f,
                          onSelected: _running
                              ? null
                              : (_) => _manualVideoSetting(() => _fpsCap = f),
                        ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  Wrap(
                    spacing: 8,
                    runSpacing: 6,
                    children: [
                      if (_keepOcclusion)
                        FilterChip(
                          label: const Text('Reuse occlusion mask'),
                          selected: _temporalOccReuse,
                          onSelected: _running
                              ? null
                              : (v) => _manualVideoSetting(
                                  () => _temporalOccReuse = v,
                                ),
                        ),
                      FilterChip(
                        label: const Text('4-Tap Fast GLES'),
                        selected: _fast4TapShader,
                        onSelected: _running
                            ? null
                            : (v) => _manualVideoSetting(
                                () => _fast4TapShader = v,
                              ),
                      ),
                      FilterChip(
                        label: const Text('Keep Partial on Cancel'),
                        selected: _keepPartialOnCancel,
                        onSelected: _running
                            ? null
                            : (v) => _manualVideoSetting(
                                () => _keepPartialOnCancel = v,
                              ),
                      ),
                      FilterChip(
                        label: const Text('ArcFace Re-Lock'),
                        selected: _identityReLock,
                        onSelected: _running
                            ? null
                            : (v) => _manualVideoSetting(
                                () => _identityReLock = v,
                              ),
                      ),
                    ],
                  ),
                  if (_keepOcclusion) ...[
                    const SizedBox(height: 6),
                    Text(
                      'Mask reuse is a separate switch from patch reuse. Turning it off '
                      'recomputes the mask when a patch refreshes. Slower, and it may miss '
                      'a moving object. Dual-face always recomputes it.',
                      style: TextStyle(
                        fontSize: 11,
                        color: cs.onSurfaceVariant,
                      ),
                    ),
                  ],
                ],
              ],
            ),
          ),
        )
      ],
    );
  }

  /// Build 120. The blend card, genuinely separate from the engine card.
  ///
  /// Both the Engine panel and the Quality panel called `_engineCard()`, which returns ONE card
  /// holding profiles, resolution, tracking AND blend / mask-expand / anti-mosaic. The panels were
  /// therefore identical - the owner read that as copy-paste, and it was literally the same
  /// widget - and Quality then appended the export card underneath it, so the panel showed
  /// everything twice.
  ///
  /// Engine now keeps the engine card. Quality gets this one plus export. The sliders are the
  /// same widgets with the same handlers as the copy inside `_engineCard`; only the panel that
  /// draws them changes.
  Widget _blendCard(ColorScheme cs) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            InkWell(
              borderRadius: BorderRadius.circular(10),
              onTap: () => setState(() => _showTuning = !_showTuning),
              child: Padding(
                padding: const EdgeInsets.symmetric(vertical: 4),
                child: Row(
                  children: [
                    Icon(Icons.tune_rounded, size: 17, color: cs.primary),
                    const SizedBox(width: 8),
                    const Expanded(
                      child: Text(
                        'Blend, Mask Expand & Anti-Mosaic',
                        style: TextStyle(fontSize: 13, fontWeight: FontWeight.w700),
                      ),
                    ),
                    Icon(
                      _showTuning
                          ? Icons.expand_less_rounded
                          : Icons.expand_more_rounded,
                    ),
                  ],
                ),
              ),
            ),
            if (_showTuning) ...[
              _slider(cs, 'Anti-Mosaic Smoothing', _antiMosaic,
                      (v) => _manualVideoSetting(() => _antiMosaic = v)),
              _slider(cs, 'Identity Blend', _identityBlend,
                      (v) => _manualVideoSetting(() => _identityBlend = v), min: 0.35),
              _slider(cs, 'Skin Color Match', _skinMatch,
                      (v) => _manualVideoSetting(() => _skinMatch = v)),
              _slider(cs, '3D Relight Match', _relight,
                      (v) => _manualVideoSetting(() => _relight = v)),
              _slider(cs, 'Edge Feather', _feather,
                      (v) => _manualVideoSetting(() => _feather = v), min: 0.15),
              _slider(cs, 'Mask Expand / Shrink', _maskExpand,
                      (v) => _manualVideoSetting(() => _maskExpand = v),
                      min: -0.25, max: 0.25, bipolar: true),
            ],
          ],
        ),
      ),
    );
  }

  Widget _sourceSection() {
    final cs = Theme.of(context).colorScheme;
    final hasStudioSrc = widget.studio.srcReady;
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        _faceLockCard(),
        // 5. Multi-Source Video Identity Card
        Card(
          child: Padding(
            padding: const EdgeInsets.all(13),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    const Expanded(
                      child: Text(
                        'Video Identity Sources',
                        style: TextStyle(
                          fontSize: 13.5,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                    ),
                    if (_videoSources.isNotEmpty)
                      TextButton(
                        onPressed: _running
                            ? null
                            : () async {
                                final m =
                                    await EngineBridge.clearVideoSources();
                                if (mounted) _applyStatusMap(m);
                              },
                        child: const Text('Use Studio'),
                      ),
                    FilledButton.tonalIcon(
                      onPressed: _running
                          ? null
                          : () => _pickSources(replace: false),
                      icon: const Icon(
                        Icons.add_photo_alternate_rounded,
                        size: 17,
                      ),
                      label: const Text('Add'),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                if (_videoSources.isEmpty)
                  Text(
                    hasStudioSrc
                        ? 'Using ${widget.studio.sources.length} Studio front photo(s); side angles below'
                        : 'Add 1 or more source faces here (or load in Studio)',
                    style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
                  )
                else
                  SizedBox(
                    height: 64,
                    child: ListView.separated(
                      scrollDirection: Axis.horizontal,
                      physics: const BouncingScrollPhysics(),
                      itemCount: _videoSources.length,
                      separatorBuilder: (_, __) => const SizedBox(width: 8),
                      itemBuilder: (ctx, i) {
                        final s = _videoSources[i];
                        final p = s['path']?.toString() ?? '';
                        final ok = s['ready'] == true;
                        return Stack(
                          children: [
                            Container(
                              width: 58,
                              height: 64,
                              decoration: BoxDecoration(
                                borderRadius: BorderRadius.circular(12),
                                border: Border.all(
                                  color: ok ? cs.primary : cs.error,
                                  width: 1.6,
                                ),
                              ),
                              child: ClipRRect(
                                borderRadius: BorderRadius.circular(10),
                                child: File(p).existsSync()
                                    ? Image.file(File(p), fit: BoxFit.cover)
                                    : const Icon(Icons.face_rounded),
                              ),
                            ),
                            Positioned(
                              top: 2,
                              right: 2,
                              child: GestureDetector(
                                onTap: _running
                                    ? null
                                    : () async {
                                        final m =
                                            await EngineBridge.removeVideoSource(
                                              s['id'].toString(),
                                            );
                                        if (mounted) _applyStatusMap(m);
                                      },
                                child: Container(
                                  padding: const EdgeInsets.all(2),
                                  decoration: const BoxDecoration(
                                    color: Colors.black87,
                                    shape: BoxShape.circle,
                                  ),
                                  child: const Icon(
                                    Icons.close_rounded,
                                    size: 12,
                                    color: Colors.white,
                                  ),
                                ),
                              ),
                            ),
                          ],
                        );
                      },
                    ),
                  ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    const Expanded(
                      child: Text(
                        'Side-angle sources',
                        style: TextStyle(
                          fontWeight: FontWeight.w700,
                          fontSize: 12.5,
                        ),
                      ),
                    ),
                    if (_videoSideSources.isNotEmpty)
                      TextButton(
                        onPressed: _running
                            ? null
                            : () async {
                                final m =
                                    await EngineBridge.clearVideoSideSources();
                                if (mounted) _applyStatusMap(m);
                              },
                        child: const Text('Clear'),
                      ),
                    FilledButton.tonalIcon(
                      onPressed: _running ? null : _pickSideSources,
                      icon: const Icon(
                        Icons.add_photo_alternate_rounded,
                        size: 17,
                      ),
                      label: const Text('Add Side'),
                    ),
                  ],
                ),
                Text(
                  _videoSideSources.isEmpty
                      ? (_videoSources.isEmpty && widget.studio.sides.isNotEmpty
                            ? 'Using Studio side faces with Studio sources.'
                            : 'Optional: side angles of the same person, for a better match.')
                      : 'Video side angles are used with the selected frontal identity in single-face mode.',
                  style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant),
                ),
                if (_videoSideSources.isNotEmpty) ...[
                  const SizedBox(height: 6),
                  SizedBox(
                    height: 64,
                    child: ListView.separated(
                      scrollDirection: Axis.horizontal,
                      itemCount: _videoSideSources.length,
                      separatorBuilder: (_, __) => const SizedBox(width: 8),
                      itemBuilder: (ctx, i) {
                        final side = _videoSideSources[i];
                        final path = side['path']?.toString() ?? '';
                        final ready = side['ready'] == true;
                        return Stack(
                          children: [
                            Container(
                              width: 58,
                              height: 64,
                              decoration: BoxDecoration(
                                borderRadius: BorderRadius.circular(12),
                                border: Border.all(
                                  color: ready ? cs.primary : cs.error,
                                  width: 1.6,
                                ),
                              ),
                              child: ClipRRect(
                                borderRadius: BorderRadius.circular(10),
                                child: File(path).existsSync()
                                    ? Image.file(File(path), fit: BoxFit.cover)
                                    : const Icon(Icons.face_rounded),
                              ),
                            ),
                            Positioned(
                              top: 2,
                              right: 2,
                              child: GestureDetector(
                                onTap: _running
                                    ? null
                                    : () async {
                                        final m =
                                            await EngineBridge.removeVideoSideSource(
                                              side['id'].toString(),
                                            );
                                        if (mounted) _applyStatusMap(m);
                                      },
                                child: Container(
                                  padding: const EdgeInsets.all(2),
                                  decoration: const BoxDecoration(
                                    color: Colors.black87,
                                    shape: BoxShape.circle,
                                  ),
                                  child: const Icon(
                                    Icons.close_rounded,
                                    size: 12,
                                    color: Colors.white,
                                  ),
                                ),
                              ),
                            ),
                          ],
                        );
                      },
                    ),
                  ),
                ],
                const SizedBox(height: 8),
                SingleChildScrollView(
                  scrollDirection: Axis.horizontal,
                  child: Row(
                    children: [
                      for (final df in [
                        ('single', 'Single Face'),
                        ('dual_2person', 'Dual Faces'),
                        ('cross_ab', 'Cross-Swap'),
                        ('morph_ab', 'Morph Blend'),
                      ])
                        Padding(
                          padding: const EdgeInsets.only(right: 6),
                          child: ChoiceChip(
                            label: Text(
                              df.$2,
                              style: const TextStyle(fontSize: 11.2),
                            ),
                            selected: _dualFaceMode == df.$1,
                            onSelected: _running
                                ? null
                                : (_) => setState(() => _dualFaceMode = df.$1),
                          ),
                        ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ),
      ],
    );
  }

  Widget _trimSection() {
    final cs = Theme.of(context).colorScheme;
    final hasVideo = _vidW > 0 && _vidH > 0;
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        // 6. Visual Timeline, Waveform, Trim, Cut-Out & Freeze-Frame
        if (hasVideo && _durationMs > 800) ...[
          Card(
            child: Padding(
              padding: const EdgeInsets.all(13),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  InkWell(
                    onTap: () => setState(() => _showTrimCuts = !_showTrimCuts),
                    child: Row(
                      children: [
                        Icon(
                          Icons.content_cut_rounded,
                          size: 17,
                          color: cs.primary,
                        ),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Text(
                            'Timeline, Trim, Cut & Freeze',
                            style: const TextStyle(
                              fontSize: 13.5,
                              fontWeight: FontWeight.w800,
                            ),
                          ),
                        ),
                        
                        Text(
                          '${_fmtDur(_trimStartMs)} → ${_fmtDur(_trimEndMs)}',
                          style: TextStyle(
                            fontSize: 11.5,
                            fontWeight: FontWeight.w700,
                            color: cs.primary,
                          ),
                        ),
                        Icon(
                          _showTrimCuts
                              ? Icons.expand_less_rounded
                              : Icons.expand_more_rounded,
                        ),
                      ],
                    ),
                  ),
                  if (_showTrimCuts) ...[
                    const SizedBox(height: 10),
                    if (_waveformPeaks.isNotEmpty)
                      SizedBox(
                        height: 36,
                        width: double.infinity,
                        child: CustomPaint(
                          painter: _WaveformPainter(
                            peaks: _waveformPeaks,
                            color: cs.primary.withValues(alpha: 0.72),
                            trimStartFrac: _trimStartMs / _durationMs,
                            trimEndFrac: _trimEndMs / _durationMs,
                          ),
                        ),
                      ),
                    const SizedBox(height: 6),
                    Row(
                      children: [
                        const Text(
                          'Scrub',
                          style: TextStyle(
                            fontSize: 11.5,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                        Expanded(
                          child: Slider(
                            value: _scrubMs.toDouble().clamp(
                              0,
                              _durationMs.toDouble(),
                            ),
                            min: 0,
                            max: _durationMs.toDouble(),
                            onChanged: _running
                                ? null
                                : (v) => setState(() => _scrubMs = v.round()),
                            onChangeEnd: _running
                                ? null
                                : (v) => _scrubPreview(v.round()),
                          ),
                        ),
                        Text(
                          _fmtDur(_scrubMs),
                          style: TextStyle(fontSize: 11.2, color: cs.primary),
                        ),
                      ],
                    ),
                    Wrap(
                      spacing: 6,
                      runSpacing: 6,
                      crossAxisAlignment: WrapCrossAlignment.center,
                      children: [
                        OutlinedButton.icon(
                          onPressed: _running ? null : () => _stepFrame(-1),
                          icon: const Icon(
                            Icons.chevron_left_rounded,
                            size: 17,
                          ),
                          label: const Text('1f'),
                          style: OutlinedButton.styleFrom(
                            visualDensity: VisualDensity.compact,
                          ),
                        ),
                        OutlinedButton.icon(
                          onPressed: _running ? null : () => _stepFrame(1),
                          icon: const Icon(
                            Icons.chevron_right_rounded,
                            size: 17,
                          ),
                          label: const Text('1f'),
                          style: OutlinedButton.styleFrom(
                            visualDensity: VisualDensity.compact,
                          ),
                        ),
                        FilledButton.tonalIcon(
                          onPressed: _running ? null : _sendFrameToStudio,
                          icon: const Icon(
                            Icons.photo_camera_back_rounded,
                            size: 15,
                          ),
                          label: const Text('Frame → Studio'),
                          style: FilledButton.styleFrom(
                            visualDensity: VisualDensity.compact,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    RenderClockBar(
                      running: _running,
                      finished: _lastRenderDuration != null && !_running,
                      elapsed: _running
                          ? _renderClock.elapsed
                          : (_lastRenderDuration ?? Duration.zero),
                      estimate: _etaSec > 0
                          ? Duration(
                              milliseconds:
                                  ((_etaSec +
                                              (_running
                                                  ? _renderClock
                                                            .elapsed
                                                            .inMilliseconds /
                                                        1000.0
                                                  : 0)) *
                                          1000)
                                      .round(),
                            )
                          : null,
                      framesDone: _frame,
                      framesTotal: _totalFrames,
                      endedBecause: _savedPartialFlag
                          ? 'stopped and saved part'
                          : null,
                    ),
                    const SizedBox(height: 6),
                    TrimBar(
                      durationMs: _durationMs,
                      startMs: _trimStartMs,
                      endMs: _trimEndMs,
                      enabled: !_running,
                      onChanged: (v) => setState(() {
                        _trimStartMs = v.start;
                        _trimEndMs = v.end;
                      }),
                      onChangeEnd: () {
                        // Jump the preview into the kept region so the trim is judged against
                        // something visible rather than guessed from two numbers.
                        _scrubMs = _trimStartMs.clamp(0, _durationMs);
                      },
                    ),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      children: [
                        OutlinedButton.icon(
                          onPressed: _running
                              ? null
                              : () {
                                  final start = _scrubMs.clamp(
                                    _trimStartMs,
                                    (_trimEndMs - 500).clamp(0, _durationMs),
                                  );
                                  final end = (start + 1500).clamp(
                                    start + 300,
                                    _trimEndMs,
                                  );
                                  if (end > start + 200) {
                                    setState(
                                      () => _cutSegments.add((start, end)),
                                    );
                                  }
                                },
                          icon: const Icon(Icons.content_cut_rounded, size: 15),
                          label: Text('Cut 1.5s @ ${_fmtDur(_scrubMs)}'),
                        ),
                        OutlinedButton.icon(
                          onPressed: _running
                              ? null
                              : () => setState(
                                  () => _freezeAtMs = _freezeAtMs >= 0
                                      ? -1
                                      : _scrubMs,
                                ),
                          icon: Icon(
                            _freezeAtMs >= 0
                                ? Icons.ac_unit_rounded
                                : Icons.pause_circle_outline_rounded,
                            size: 15,
                          ),
                          label: Text(
                            _freezeAtMs >= 0
                                ? 'Freeze @ ${_fmtDur(_freezeAtMs)} (Clear)'
                                : 'Freeze @ ${_fmtDur(_scrubMs)}',
                          ),
                        ),
                      ],
                    ),
                    if (_cutSegments.isNotEmpty) ...[
                      const SizedBox(height: 6),
                      Wrap(
                        spacing: 6,
                        children: [
                          for (int i = 0; i < _cutSegments.length; i++)
                            InputChip(
                              label: Text(
                                'Cut ${_fmtDur(_cutSegments[i].$1)}–${_fmtDur(_cutSegments[i].$2)}',
                                style: const TextStyle(fontSize: 11),
                              ),
                              onDeleted: _running
                                  ? null
                                  : () => setState(
                                      () => _cutSegments.removeAt(i),
                                    ),
                            ),
                        ],
                      ),
                    ],
                    const Divider(height: 18),
                    Row(
                      children: [
                        Icon(
                          Icons.playlist_add_rounded,
                          size: 16,
                          color: cs.primary,
                        ),
                        const SizedBox(width: 6),
                        Expanded(
                          child: Text(
                            _extraClips.isEmpty
                                ? 'Multi-Clip Stitcher (Optional)'
                                : 'Stitched Clips (+${_extraClips.length})',
                            style: const TextStyle(
                              fontSize: 12.2,
                              fontWeight: FontWeight.w700,
                            ),
                          ),
                        ),
                        if (_extraClips.isNotEmpty)
                          TextButton(
                            onPressed: _running ? null : _clearExtraClips,
                            child: const Text('Clear'),
                          ),
                        OutlinedButton.icon(
                          onPressed: _running ? null : _addExtraClip,
                          icon: const Icon(Icons.add_rounded, size: 15),
                          label: const Text('Add Clip'),
                          style: OutlinedButton.styleFrom(
                            visualDensity: VisualDensity.compact,
                          ),
                        ),
                      ],
                    ),
                    if (_extraClips.isNotEmpty)
                      Wrap(
                        spacing: 6,
                        runSpacing: 4,
                        children: [
                          for (int i = 0; i < _extraClips.length; i++)
                            Chip(
                              label: Text(
                                'Clip ${i + 2}: ${_fmtDur((_extraClips[i]['durationMs'] as num?)?.toInt() ?? 0)}',
                                style: const TextStyle(fontSize: 11),
                              ),
                              visualDensity: VisualDensity.compact,
                            ),
                        ],
                      ),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 10),
        ],

        // "Models for this render" used to sit here: three stage pickers, each with a
        // paragraph of caveats, on a screen whose real job is choosing a clip. The same
        // choices live in Settings -> Defaults and on the Studio tab, so the card was a
        // third place to set one thing.
      ],
    );
  }

  /// Export format and the live toggles that belong with it.
  ///
  /// Build 1.1.0.30e: this was its own top-level section called "Export", which the owner
  /// called out as a page that earns nothing - it is four switches, and a whole page in
  /// the switcher implies a workflow. It is a card on the Quality page now: the two
  /// answer the same question (what the output will be), and nothing was removed.
  Widget _exportCard() => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      // 2. Export format + live toggles
      Card(
        child: Padding(
          padding: const EdgeInsets.all(12),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Wrap(
                spacing: 8,
                runSpacing: 6,
                children: [
                  for (final fmt in [
                    ('mp4', 'MP4 H.264'),
                    ('hevc', 'HEVC H.265'),
                    ('gif', 'Animated GIF'),
                  ])
                    ChoiceChip(
                      label: Text(
                        fmt.$2,
                        style: const TextStyle(fontSize: 11.5),
                      ),
                      selected: _exportFormat == fmt.$1,
                      onSelected: _running
                          ? null
                          : (_) => setState(() => _exportFormat = fmt.$1),
                    ),
                  FilterChip(
                    avatar: Icon(
                      _livePreview
                          ? Icons.visibility_rounded
                          : Icons.visibility_off_rounded,
                      size: 15,
                    ),
                    label: const Text(
                      'Live Preview',
                      style: TextStyle(fontSize: 11.5),
                    ),
                    selected: _livePreview,
                    onSelected: (v) {
                      _haptic();
                      if (!v) _stopSbsLoopTimer();
                      setState(() {
                        _livePreview = v;
                        if (!v) {
                          _livePreviewPath = null;
                          _sbsPaths = const [];
                          _sbsPanes = const [];
                          _sbsLoopIdx = 0;
                        }
                      });
                      EngineBridge.setVideoRuntimeFlags(livePreview: v);
                    },
                  ),
                  FilterChip(
                    avatar: const Icon(Icons.speed_rounded, size: 15),
                    label: const Text(
                      'Metrics',
                      style: TextStyle(fontSize: 11.5),
                    ),
                    selected: _showMetrics,
                    onSelected: (v) {
                      _haptic();
                      setState(() => _showMetrics = v);
                      EngineBridge.setVideoRuntimeFlags(showMetrics: v);
                    },
                  ),
                  FilterChip(
                    avatar: const Icon(Icons.face_rounded, size: 15),
                    label: const Text(
                      'Face Rec %',
                      style: TextStyle(fontSize: 11.5),
                    ),
                    selected: _faceRecMetric,
                    onSelected: (v) {
                      _haptic();
                      setState(() => _faceRecMetric = v);
                      EngineBridge.setVideoRuntimeFlags(faceRecMetric: v);
                    },
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    ],
  );

  /// The render progress panel: percentage, frame clock, per-stage averages, the live log.
  ///
  /// Build 1.1.0.30e: this was the entire "Progress" page. Progress and Status both answered
  /// "how is it going", and the panel is `if (_running)`, so most of the time the page you were
  /// told to open had a blank body. It is the first thing on the Status page now, still under
  /// exactly the condition it always had - and because an empty Column takes no room, Status
  /// shows nothing extra when nothing is rendering.

  Widget _progressCard() {
    final cs = Theme.of(context).colorScheme;
    final hasOutput = _outputPath != null && File(_outputPath!).existsSync();
    final canRender =
        _vidW > 0 &&
        _vidH > 0 &&
        (_videoSources.any((s) => s['ready'] == true) ||
            widget.studio.srcReady);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // 3. Progress + Live Metrics & Logic Panel
        if (_running || (_showMetrics && _frame > 0)) ...[
          Card(
            child: Padding(
              padding: const EdgeInsets.all(13),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  if (_running) ...[
                    Row(
                      children: [
                        Text(
                          'Rendering · $_logicTag',
                          style: const TextStyle(
                            fontWeight: FontWeight.w800,
                            fontSize: 13,
                          ),
                        ),
                        const Spacer(),
                        Text(
                          '${(_progress * 100).toStringAsFixed(0)}% · ETA ${_etaSec.toStringAsFixed(0)}s',
                          style: TextStyle(
                            fontWeight: FontWeight.w700,
                            color: cs.primary,
                            fontSize: 12.2,
                          ),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    ClipRRect(
                      borderRadius: BorderRadius.circular(999),
                      child: LinearProgressIndicator(
                        value: _progress,
                        minHeight: 7,
                      ),
                    ),
                    const SizedBox(height: 8),
                  ],
                  if (_showMetrics)
                    Wrap(
                      spacing: 10,
                      runSpacing: 6,
                      children: [
                        // min/avg/max is the honest frame metric: one average cannot show
                        // throttling, a scene cut or keyframe spikes, which is exactly where
                        // a provider change would actually appear.
                        _metricChip(
                          cs,
                          'Avg',
                          '${_avgMs.toStringAsFixed(0)} ms/f',
                        ),
                        if (_timedFrames > 0) ...[
                          _metricChip(
                            cs,
                            'Min',
                            '${_minMs.toStringAsFixed(0)} ms/f',
                          ),
                          _metricChip(
                            cs,
                            'Max',
                            '${_maxMs.toStringAsFixed(0)} ms/f',
                          ),
                        ],
                        _metricChip(
                          cs,
                          'Speed',
                          '${_fpsOut.toStringAsFixed(1)} fps',
                        ),
                        // Stage values averaged over the frames we actually timed, not the
                        // last frame's numbers.
                        _metricChip(
                          cs,
                          'Detect',
                          '${_stageAvg(_sumDetectMs).toStringAsFixed(0)} ms',
                        ),
                        _metricChip(
                          cs,
                          'Swap',
                          '${_patchAvgSwapMs.toStringAsFixed(0)} ms'
                          '${_patchFrames > 0 ? ' (${_patchFrames}f)' : ''}',
                        ),
                        _metricChip(
                          cs,
                          'Encode',
                          '${_stageAvg(_sumEncodeMs).toStringAsFixed(0)} ms',
                        ),
                        if (_mode == 'adaptive_neural' &&
                            _dualFaceMode != 'dual_2person' &&
                            _dualFaceMode != 'cross_ab')
                          _metricChip(
                            cs,
                            'Patch refresh',
                            '${_keyframeRatio.toStringAsFixed(0)}%',
                          ),
                        if (_faceRecMetric &&
                            _baseMatchPct != null &&
                            _swapMatchPct != null)
                          _metricChip(
                            cs,
                            'ArcFace Match',
                            '${_baseMatchPct!.toStringAsFixed(0)}% → ${_swapMatchPct!.toStringAsFixed(0)}%',
                          ),
                      ],
                    ),
                ],
              ),
            ),
          ),
        ],

        // Preflight used to sit here. It refused too many clips that rendered fine, so it
        // went back to Lab as a manual check. A verdict nobody trusts is worse than no
        // verdict: it trains you to ignore the space above Render.
        // Keep the primary action full-width; secondary actions wrap on
        // narrow phones instead of squeezing it into a vertical strip.
        // The primary render button lives in the pinned footer now, so it cannot scroll away and
        // there is exactly one of it.
        if (!_running && (canRender || hasOutput)) ...[
          const SizedBox(height: 8),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              if (canRender)
                FilledButton.tonalIcon(
                  onPressed: () => _startSwap(snippet2s: true),
                  icon: const Icon(Icons.preview_rounded, size: 18),
                  label: const Text('2s Test'),
                  style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
                ),
              if (hasOutput && _lastVideoMeta != null)
                OutlinedButton.icon(
                  onPressed: () => ResultDetailsSheet.show(
                    context,
                    title: 'Video Swap Export',
                    subtitle:
                        '${_exportFormat.toUpperCase()} · ${_maxResolution == 1920 ? 'Original' : '${_maxResolution}p'} · ${_avgMs.toStringAsFixed(0)} ms/f',
                    type: _exportFormat == 'gif' ? 'gif' : 'video',
                    meta: _lastVideoMeta!,
                  ),
                  icon: const Icon(Icons.info_outline_rounded, size: 18),
                  label: const Text('Details'),
                  style: OutlinedButton.styleFrom(
                    minimumSize: const Size(0, 48),
                  ),
                ),
              if (hasOutput)
                FilledButton.tonalIcon(
                  onPressed: widget.onOpenGallery,
                  icon: const Icon(Icons.collections_rounded, size: 18),
                  label: const Text('Vault'),
                  style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
                ),
            ],
          ),
        ],

        if (_statusMsg != null && _statusMsg!.isNotEmpty) ...[
          const SizedBox(height: 8),
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            decoration: BoxDecoration(
              color: cs.surfaceContainerHigh,
              borderRadius: BorderRadius.circular(12),
            ),
            child: Text(
              _statusMsg!,
              style: TextStyle(fontSize: 12.2, color: cs.onSurfaceVariant),
            ),
          ),
        ],
      ],
    );
  }

  Widget _statusSection() {
    final cs = Theme.of(context).colorScheme;
    final hasVideo = _vidW > 0 && _vidH > 0;
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        // The old Progress page, merged in. It is empty unless a render is running.
        _progressCard(),
        // Ambient status line. The reference layout puts one short sentence about the clip
        // above the picture rather than a panel of numbers, on the principle that the thing
        // you look at most should not be buried in the thing you read least. It states a
        // fact, not a progress metric.
        if (hasVideo)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Row(
              children: [
                Icon(
                  _running ? Icons.sync_rounded : Icons.info_outline_rounded,
                  size: 15,
                  color: cs.onSurfaceVariant,
                ),
                const SizedBox(width: 7),
                Expanded(
                  child: Text(
                    _running
                        ? 'Rendering · ${_fmtDur(_trimEndMs - _trimStartMs)} clip'
                        : '${_fmtDur(_trimEndMs - _trimStartMs)} selected'
                              '${_trimEndMs - _trimStartMs < _durationMs ? ' · trimmed' : ' · whole clip'}',
                    style: TextStyle(
                      fontSize: 12,
                      height: 1.35,
                      color: cs.onSurfaceVariant,
                    ),
                    overflow: TextOverflow.ellipsis,
                  ),
                ),
              ],
            ),
          ),
      ],
    );
  }

  /// Per-frame average of a stage total, or 0 before any frame has been timed.
  double _stageAvg(double sum) => _timedFrames > 0 ? sum / _timedFrames : 0.0;

  /// Average cost of a frame that actually ran a neural patch.
  ///
  /// The old average divided patch time by every frame, including the ~38% that reuse a
  /// cached patch and run no swapper at all. That is why the Status page could show
  /// "Swap 1891 ms" next to "1597 ms/frame": the two numbers were averaged over different
  /// populations. This divides by patch frames only, so it answers the real question -
  /// "what does a refresh cost?" - and the reuse cost stays visible in the frame average.
  double get _patchAvgSwapMs => _patchFrames > 0 ? _sumSwapMsAll / _patchFrames : 0.0;

  Widget _metricChip(ColorScheme cs, String label, String value) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 5),
      decoration: BoxDecoration(
        color: cs.surfaceContainerHigh,
        borderRadius: BorderRadius.circular(10),
      ),
      child: RichText(
        text: TextSpan(
          style: TextStyle(fontSize: 11.2, color: cs.onSurfaceVariant),
          children: [
            TextSpan(text: '$label '),
            TextSpan(
              text: value,
              style: TextStyle(fontWeight: FontWeight.w800, color: cs.primary),
            ),
          ],
        ),
      ),
    );
  }

  Widget _slider(
    ColorScheme cs,
    String label,
    double val,
    ValueChanged<double> onChanged, {
    double min = 0.0,
    double max = 1.0,
    bool bipolar = false,
  }) {
    // Build 121: the printed number follows the THUMB, not the raw value. It used to be
    // `${val * 100}` while the track positions the thumb at (val - min) / (max - min), so the
    // three sliders with a shifted range (Identity Blend min 0.35, Edge Feather min 0.15,
    // Mask Expand -0.25..0.25) showed a number that disagreed with the position - two sliders
    // reading "65%" sat at different places on their tracks. Display only; `onChanged` still
    // receives the raw engine value.
    final String percentLabel = bipolar
        ? '${val > 0 ? '+' : ''}${(val / max * 100).round()}%'
        : '${((val - min) / (max - min) * 100).round()}%';
    return Column(
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                label,
                style: const TextStyle(
                  fontSize: 12.2,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
            Text(
              percentLabel,
              style: TextStyle(
                fontSize: 12,
                fontWeight: FontWeight.w700,
                color: cs.primary,
              ),
            ),
          ],
        ),
        Slider(
          value: val.clamp(min, max),
          min: min,
          max: max,
          onChanged: _running ? null : onChanged,
        ),
      ],
    );
  }
}

class _WaveformPainter extends CustomPainter {
  final List<double> peaks;
  final Color color;
  final double trimStartFrac;
  final double trimEndFrac;

  const _WaveformPainter({
    required this.peaks,
    required this.color,
    required this.trimStartFrac,
    required this.trimEndFrac,
  });

  @override
  void paint(Canvas canvas, Size size) {
    if (peaks.isEmpty || size.width <= 0 || size.height <= 0) return;
    final barW = size.width / peaks.length;
    final activePaint = Paint()..color = color;
    final dimPaint = Paint()..color = color.withValues(alpha: 0.22);

    for (int i = 0; i < peaks.length; i++) {
      final frac = i / peaks.length;
      final inside = frac >= trimStartFrac && frac <= trimEndFrac;
      final h = (peaks[i].clamp(0.08, 1.0) * size.height);
      final top = (size.height - h) * 0.5;
      canvas.drawRRect(
        RRect.fromRectAndRadius(
          Rect.fromLTWH(i * barW + 1, top, (barW - 2).clamp(1.5, 6.0), h),
          const Radius.circular(2),
        ),
        inside ? activePaint : dimPaint,
      );
    }
  }

  @override
  bool shouldRepaint(covariant _WaveformPainter oldDelegate) =>
      oldDelegate.peaks != peaks ||
      oldDelegate.trimStartFrac != trimStartFrac ||
      oldDelegate.trimEndFrac != trimEndFrac;
}
