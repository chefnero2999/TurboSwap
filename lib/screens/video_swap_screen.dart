import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';
import '../widgets/inline_video_player.dart';

class VideoSwapScreen extends StatefulWidget {
  final AppSettingsModel settings;
  final StudioSnapshot studio;
  final bool coreModelsReady;
  final VoidCallback onVaultUpdated;
  final VoidCallback onOpenGallery;
  final void Function(StudioSnapshot snap)? onSendFrameToStudio;
  final ValueChanged<bool>? onTabSwipeLockChanged;

  const VideoSwapScreen({
    super.key,
    required this.settings,
    required this.studio,
    required this.coreModelsReady,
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
  String? _outputPath;
  bool _inlinePreviewPlaying = false;
  int _vidW = 0;
  int _vidH = 0;
  int _durationMs = 0;
  double _vidFps = 30.0;
  bool _hasAudio = false;
  List<double> _waveformPeaks = const [];

  // Trim, Cuts & Freeze
  int _trimStartMs = 0;
  int _trimEndMs = 0;
  int _scrubMs = 0;
  final List<(int, int)> _cutSegments = [];
  int _freezeAtMs = -1;
  int _freezeHoldMs = 1500;

  // Multi-source list & stitched extra clips dedicated to Video tab
  List<Map<String, dynamic>> _videoSources = const [];
  List<Map<String, dynamic>> _extraClips = const [];

  // Core Render controls
  late String _mode;
  late int _keyframeInterval;
  late int _maxResolution;
  late int _fpsCap;
  bool _keepOcclusion = false;
  bool _hdRestore256 = false;
  late bool _livePreview;
  late bool _showMetrics;
  late bool _faceRecMetric;
  late bool _keepPartialOnCancel;

  // Pro Editor Mode & Format
  bool _editorOnlyNoSwap = false;
  String _exportFormat = 'mp4'; // 'mp4' | 'hevc' | 'gif'
  double _speed = 1.0;
  String _speedRampCurve = 'flat'; // 'flat' | 'ease' | 'bullet'
  String _aspectRatio = 'orig'; // 'orig' | '9:16' | '16:9' | '1:1' | '4:5'
  bool _faceAutoZoom = false;
  late bool _blurredPad;
  int _rotateDeg = 0;
  bool _flipH = false;
  bool _flipV = false;
  bool _splitScreenBeforeAfter = false;
  String _dualFaceMode = 'single'; // 'single' | 'dual' | 'cross' | 'morph'
  String _morphCurve = 'linear';

  // Engine Performance & Mask
  late double _identityBlend;
  late double _skinMatch;
  late double _relight;
  late double _feather;
  late double _antiMosaic;
  late double _maskExpand;
  bool _opticalFlowTracking = true;
  bool _temporalOccReuse = true;
  bool _fast4TapShader = true;
  bool _privacyBlurBystanders = false;
  bool _portraitBokeh = false;
  double _bokehStrength = 0.55;
  bool _identityReLock = false;

  // Color Grade & Retro FX + Overlay / Playback Mode
  final List<double> _gradeParams = List<double>.filled(24, 0.0);
  String _gradePreset = 'none';
  double _vhsRetro = 0.0;
  double _halation = 0.0;
  double _glitchFx = 0.0;
  double _kenBurnsZoom = 0.0;
  String _playbackMode = 'normal'; // 'normal' | 'reverse' | 'boomerang'
  final TextEditingController _captionCtrl = TextEditingController();
  String _captionPosition = 'bottom'; // 'top' | 'center' | 'bottom'
  bool _watermarkEnabled = false;

  // Audio Studio
  double _origAudioVol = 1.0;
  String? _bgmUri;
  double _bgmVol = 0.35;
  late bool _autoDucking;
  double _eqBass = 0.0;
  double _eqMid = 0.0;
  double _eqTreble = 0.0;
  String _voiceFx = 'none'; // 'none' | 'deep' | 'chipmunk' | 'radio'

  // Section expansion toggles
  bool _showTrimCuts = true;
  bool _showCanvasFx = false;
  bool _showAudio = false;
  bool _showEngine = false;
  bool _showTuning = false;

  // Live progress & metrics
  bool _running = false;
  int _frame = 0;
  int _totalFrames = 0;
  double _progress = 0.0;
  double _avgMs = 0.0;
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

  @override
  void initState() {
    super.initState();
    _mode = widget.settings.defaultVideoMode;
    _keyframeInterval = widget.settings.defaultVideoKeyframe;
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
    _blurredPad = widget.settings.defaultBlurredPad;
    _autoDucking = widget.settings.defaultAudioDucking;
    _exportFormat = widget.settings.videoCodec == 'hevc' ? 'hevc' : 'mp4';

    _sub = EngineBridge.videoEvents().listen((ev) {
      if (!mounted) return;
      final st = ev['status']?.toString() ?? '';
      setState(() {
        if (ev['previewPath'] != null) {
          _livePreviewPath = ev['previewPath'].toString();
        }
        if (st == 'running') {
          _running = true;
          _savedPartialFlag = false;
          _frame = (ev['frame'] as num?)?.toInt() ?? _frame;
          _totalFrames = (ev['totalFrames'] as num?)?.toInt() ?? _totalFrames;
          _progress = (ev['progress'] as num?)?.toDouble() ?? _progress;
          _avgMs = (ev['avgMs'] as num?)?.toDouble() ?? _avgMs;
          _fpsOut = (ev['fps'] as num?)?.toDouble() ?? _fpsOut;
          _etaSec = (ev['etaSeconds'] as num?)?.toDouble() ?? _etaSec;
          _detectMs = (ev['detectMs'] as num?)?.toDouble() ?? _detectMs;
          _swapMs = (ev['swapMs'] as num?)?.toDouble() ?? _swapMs;
          _encodeMs = (ev['encodeMs'] as num?)?.toDouble() ?? _encodeMs;
          _keyframeRatio = (ev['keyframeRatio'] as num?)?.toDouble() ?? _keyframeRatio;
          if (ev['logic'] != null) _logicTag = ev['logic'].toString();
          if (ev['baseMatchPct'] != null) _baseMatchPct = (ev['baseMatchPct'] as num).toDouble();
          if (ev['swapMatchPct'] != null) _swapMatchPct = (ev['swapMatchPct'] as num).toDouble();
          _statusMsg = null;
        } else if (st == 'completed') {
          _running = false;
          _savedPartialFlag = false;
          _progress = 1.0;
          _frame = (ev['frame'] as num?)?.toInt() ?? _frame;
          _totalFrames = (ev['totalFrames'] as num?)?.toInt() ?? _totalFrames;
          _avgMs = (ev['avgMs'] as num?)?.toDouble() ?? _avgMs;
          _fpsOut = (ev['fps'] as num?)?.toDouble() ?? _fpsOut;
          final totalSec = (ev['totalSeconds'] as num?)?.toDouble() ?? 0.0;
          _outputPath = ev['outputPath']?.toString();
          if (ev['baseMatchPct'] != null) _baseMatchPct = (ev['baseMatchPct'] as num).toDouble();
          if (ev['swapMatchPct'] != null) _swapMatchPct = (ev['swapMatchPct'] as num).toDouble();
          _statusMsg = 'Saved to App Gallery in ${totalSec.toStringAsFixed(1)}s (${_avgMs.toStringAsFixed(0)} ms/f)';
          widget.onVaultUpdated();
        } else if (st == 'cancelled_saved') {
          _running = false;
          _savedPartialFlag = true;
          _frame = (ev['frame'] as num?)?.toInt() ?? _frame;
          _avgMs = (ev['avgMs'] as num?)?.toDouble() ?? _avgMs;
          _outputPath = ev['outputPath']?.toString();
          _statusMsg = 'Cancelled — partial video (${_frame}f) kept in App Gallery';
          widget.onVaultUpdated();
        } else if (st == 'cancelled') {
          _running = false;
          _savedPartialFlag = false;
          _statusMsg = 'Video render cancelled';
        } else if (st == 'error') {
          _running = false;
          _statusMsg = ev['error']?.toString() ?? 'Video render error';
        }
      });
    });

    refresh();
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
    final rawClips = (m['extraClips'] as List<dynamic>? ?? const [])
        .map((e) => Map<String, dynamic>.from(e as Map))
        .toList();
    setState(() {
      _running = m['running'] == true;
      _videoSources = rawSrcs;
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
        _inlinePreviewPlaying = false;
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
    _sub?.cancel();
    _captionCtrl.dispose();
    super.dispose();
  }

  void _haptic() {
    HapticFeedback.selectionClick();
  }

  Future<void> _pickVideo() async {
    if (_running) return;
    final res = await EngineBridge.pickVideo();
    if (!mounted || res['cancelled'] == true) return;
    if (res['ready'] == true) {
      setState(() {
        _videoUri = res['uri']?.toString();
        _inlinePreviewPlaying = false;
        _vidW = (res['width'] as num?)?.toInt() ?? 0;
        _vidH = (res['height'] as num?)?.toInt() ?? 0;
        _durationMs = (res['durationMs'] as num?)?.toInt() ?? 0;
        _vidFps = (res['fps'] as num?)?.toDouble() ?? 30.0;
        _hasAudio = res['hasAudio'] == true;
        _thumbPath = res['thumbPath']?.toString();
        _scrubThumbPath = null;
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
      setState(() => _statusMsg = res['error']?.toString() ?? 'Could not inspect video');
    }
  }

  Future<void> _clearVideo() async {
    if (_running) return;
    final m = await EngineBridge.clearVideo();
    if (!mounted) return;
    _applyStatusMap(m);
    setState(() {
      _outputPath = null;
      _livePreviewPath = null;
      _inlinePreviewPlaying = false;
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
    final stepMs = (1000.0 / (_vidFps > 1 ? _vidFps : 30.0)).round().clamp(16, 100);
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
        SnackBar(content: Text('Frame @ ${_fmtDur(_scrubMs)} sent to Photo Studio')),
      );
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(res['error']?.toString() ?? 'Could not extract frame')),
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
        SnackBar(content: Text(res['error']?.toString() ?? 'Could not add extra clip')),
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
    final res = await EngineBridge.pickVideoSources(multiple: true, replace: replace);
    if (!mounted || res['cancelled'] == true) return;
    _applyStatusMap(res);
  }

  Future<void> _pickBgm() async {
    if (_running) return;
    final res = await EngineBridge.pickBgmAudio();
    if (!mounted || res['cancelled'] == true) return;
    setState(() => _bgmUri = res['uri']?.toString());
  }

  void _applyGradePreset(String id) {
    _haptic();
    setState(() {
      _gradePreset = id;
      for (int i = 0; i < 24; i++) {
        _gradeParams[i] = 0.0;
      }
      switch (id) {
        case 'cinema':
          _gradeParams[1] = 0.18;
          _gradeParams[3] = 0.14;
          _gradeParams[7] = 0.22;
          _gradeParams[18] = 0.35;
          break;
        case 'noir':
          _gradeParams[1] = 0.30;
          _gradeParams[2] = -0.95;
          _gradeParams[18] = 0.45;
          _gradeParams[19] = 0.28;
          break;
        case 'golden':
          _gradeParams[0] = 0.06;
          _gradeParams[3] = 0.35;
          _gradeParams[13] = 0.25;
          _gradeParams[18] = 0.22;
          break;
        case 'cyber':
          _gradeParams[1] = 0.22;
          _gradeParams[2] = 0.28;
          _gradeParams[3] = -0.28;
          _gradeParams[4] = 0.18;
          break;
        case 'vintage':
          _gradeParams[1] = -0.10;
          _gradeParams[2] = -0.22;
          _gradeParams[18] = 0.30;
          _gradeParams[19] = 0.32;
          break;
      }
    });
  }

  Future<void> _startSwap({bool snippet2s = false}) async {
    if (_running) return;
    _haptic();
    setState(() {
      _outputPath = null;
      _livePreviewPath = null;
      _savedPartialFlag = false;
      _progress = 0.0;
      _frame = 0;
      _baseMatchPct = null;
      _swapMatchPct = null;
      _statusMsg = snippet2s
          ? 'Rendering 2s fast preview snippet...'
          : (_editorOnlyNoSwap ? 'Rendering Pro Editor export...' : 'Starting video swap pipeline...');
    });
    final cutJson = _cutSegments.isEmpty
        ? ''
        : jsonEncode(_cutSegments.map((c) => {'startMs': c.$1, 'endMs': c.$2}).toList());

    final res = await EngineBridge.startVideoSwap(
      mode: _mode,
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
      editorOnlyNoSwap: _editorOnlyNoSwap,
      previewSnippet2s: snippet2s,
      speed: _speed,
      speedRampCurve: _speedRampCurve,
      aspectRatio: _aspectRatio,
      faceAutoZoom: _faceAutoZoom,
      blurredPad: _blurredPad,
      rotateDeg: _rotateDeg,
      flipH: _flipH,
      flipV: _flipV,
      cutSegmentsJson: cutJson,
      freezeAtMs: _freezeAtMs,
      freezeHoldMs: _freezeAtMs >= 0 ? _freezeHoldMs : 0,
      dualFaceMode: _dualFaceMode,
      morphCurve: _morphCurve,
      splitScreenBeforeAfter: _splitScreenBeforeAfter,
      exportFormat: _exportFormat,
      maskExpand: _maskExpand,
      opticalFlowTracking: _opticalFlowTracking,
      temporalOccReuse: _temporalOccReuse,
      fast4TapShader: _fast4TapShader,
      gradeParams: _gradeParams,
      vhsRetro: _vhsRetro,
      halation: _halation,
      glitchFx: _glitchFx,
      kenBurnsZoom: _kenBurnsZoom,
      playbackMode: _playbackMode,
      captionText: _captionCtrl.text.trim(),
      captionPosition: _captionPosition,
      watermarkEnabled: _watermarkEnabled,
      origAudioVol: _origAudioVol,
      bgmUri: _bgmUri,
      bgmVol: _bgmVol,
      autoDucking: _autoDucking,
      eqBass: _eqBass,
      eqMid: _eqMid,
      eqTreble: _eqTreble,
      voiceFx: _voiceFx,
      privacyBlurBystanders: _privacyBlurBystanders,
      portraitBokeh: _portraitBokeh,
      bokehStrength: _bokehStrength,
      identityReLock: _identityReLock,
    );
    if (!mounted) return;
    if (res['ok'] != true) {
      setState(() => _statusMsg = res['error']?.toString() ?? 'Failed to start');
    }
  }

  Future<void> _playOutput() async {
    final res = await EngineBridge.playOutputVideo();
    if (!mounted) return;
    if (res['ok'] != true) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(res['error']?.toString() ?? 'Could not open player')),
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

  void _applyTrimPresetSec(int seconds) {
    if (_durationMs <= 0) return;
    _haptic();
    setState(() {
      _trimStartMs = 0;
      _trimEndMs = seconds <= 0 ? _durationMs : (seconds * 1000).clamp(500, _durationMs);
    });
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final hasVideo = _vidW > 0 && _vidH > 0;
    final hasVideoSrc = _videoSources.any((s) => s['ready'] == true);
    final hasStudioSrc = widget.studio.srcReady;
    final hasAnySource = hasVideoSrc || hasStudioSrc;
    final canRender = hasVideo && (_editorOnlyNoSwap || hasAnySource);

    final previewFile = (_livePreview && _livePreviewPath != null && File(_livePreviewPath!).existsSync())
        ? _livePreviewPath
        : (_scrubThumbPath != null && File(_scrubThumbPath!).existsSync()
            ? _scrubThumbPath
            : (_thumbPath != null && File(_thumbPath!).existsSync() ? _thumbPath : null));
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
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                  decoration: BoxDecoration(
                    color: cs.primary.withValues(alpha: 0.14),
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text(
                    '${_vidW}×$_vidH · ${_fmtDur(_trimEndMs - _trimStartMs)}',
                    style: TextStyle(fontSize: 11.2, fontWeight: FontWeight.w700, color: cs.primary),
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
      body: ListView(
        physics: const BouncingScrollPhysics(),
        padding: const EdgeInsets.fromLTRB(14, 4, 14, 28),
        children: [
          // 1. Video Viewport / Live Preview
          RepaintBoundary(
            child: Card(
              clipBehavior: Clip.antiAlias,
              child: Column(
                children: [
                  AspectRatio(
                    aspectRatio: 16 / 10,
                    child: Container(
                      color: cs.surfaceContainerLowest,
                      child: previewFile == null
                          ? InkWell(
                              onTap: _running ? null : _pickVideo,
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
                                      child: Icon(Icons.video_library_rounded, size: 34, color: cs.primary),
                                    ),
                                    const SizedBox(height: 12),
                                    const Text('Tap to Pick Target Video', style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800)),
                                    const SizedBox(height: 4),
                                    Text(
                                      'Face Swap + Offline Pro Video Editor · MP4 / HEVC / GIF',
                                      style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
                                    ),
                                  ],
                                ),
                              ),
                            )
                          : (_inlinePreviewPlaying && !_running && (hasOutput || _videoUri != null))
                              ? Stack(
                                  fit: StackFit.expand,
                                  children: [
                                    InlineVideoPlayer(
                                      source: hasOutput ? _outputPath! : _videoUri!,
                                      trimStartMs: hasOutput ? 0 : _trimStartMs,
                                      trimEndMs: hasOutput ? 0 : _trimEndMs,
                                      height: 200,
                                    ),
                                    Positioned(
                                      top: 10,
                                      right: 10,
                                      child: GestureDetector(
                                        onTap: () => setState(() => _inlinePreviewPlaying = false),
                                        child: Container(
                                          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                                          decoration: BoxDecoration(
                                            color: Colors.black.withValues(alpha: 0.72),
                                            borderRadius: BorderRadius.circular(999),
                                          ),
                                          child: const Text(
                                            'Exit Player',
                                            style: TextStyle(color: Colors.white, fontSize: 11, fontWeight: FontWeight.w700),
                                          ),
                                        ),
                                      ),
                                    ),
                                  ],
                                )
                              : Stack(
                              fit: StackFit.expand,
                              children: [
                                Image.file(
                                  File(previewFile),
                                  key: ValueKey(previewFile),
                                  gaplessPlayback: true,
                                  fit: BoxFit.contain,
                                ),
                                Positioned(
                                  top: 10,
                                  left: 10,
                                  child: Container(
                                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                                    decoration: BoxDecoration(
                                      color: Colors.black.withValues(alpha: 0.68),
                                      borderRadius: BorderRadius.circular(999),
                                    ),
                                    child: Text(
                                      _running
                                          ? (_livePreview
                                              ? 'LIVE $_frame/$_totalFrames · ${_avgMs.toStringAsFixed(0)}ms/f'
                                              : 'Preview Paused · $_frame/$_totalFrames')
                                          : (hasOutput
                                              ? (_savedPartialFlag ? 'Partial Output Saved' : 'Export Ready (${_exportFormat.toUpperCase()})')
                                              : '${_vidFps.toStringAsFixed(0)} fps · ${_hasAudio ? 'Audio' : 'Silent'} · ${_aspectRatio == 'orig' ? 'Orig' : _aspectRatio}'),
                                      style: const TextStyle(color: Colors.white, fontSize: 11.2, fontWeight: FontWeight.w700),
                                    ),
                                  ),
                                ),
                                if (!_running && (hasOutput || _videoUri != null))
                                  Positioned(
                                    top: 10,
                                    right: 10,
                                    child: FilledButton.tonalIcon(
                                      onPressed: () => setState(() => _inlinePreviewPlaying = true),
                                      icon: const Icon(Icons.play_circle_fill_rounded, size: 17),
                                      label: Text(hasOutput ? 'Inline Play' : 'Loop Trim'),
                                      style: FilledButton.styleFrom(visualDensity: VisualDensity.compact),
                                    ),
                                  ),
                                if (hasOutput && !_running)
                                  Center(
                                    child: FilledButton.icon(
                                      onPressed: _playOutput,
                                      icon: const Icon(Icons.play_arrow_rounded),
                                      label: Text(_savedPartialFlag ? 'Play Partial Output' : 'Play ${_exportFormat.toUpperCase()}'),
                                    ),
                                  ),
                              ],
                            ),
                    ),
                  ),
                  if (hasVideo)
                    Container(
                      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                      color: cs.surfaceContainerHigh,
                      child: Row(
                        children: [
                          Text(
                            'Clip: ${_fmtDur(_durationMs)} · Trim: ${_fmtDur(_trimStartMs)}–${_fmtDur(_trimEndMs)}',
                            style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant, fontWeight: FontWeight.w600),
                          ),
                          const Spacer(),
                          TextButton.icon(
                            onPressed: _running ? null : _pickVideo,
                            icon: const Icon(Icons.swap_horiz_rounded, size: 16),
                            label: const Text('Change'),
                            style: TextButton.styleFrom(visualDensity: VisualDensity.compact),
                          ),
                        ],
                      ),
                    ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 10),

          // 2. Mode Switcher (Swap + Edit vs Editor-Only) + Export Format + Live Toggles
          Card(
            child: Padding(
              padding: const EdgeInsets.all(12),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  SegmentedButton<bool>(
                    segments: const [
                      ButtonSegment(value: false, icon: Icon(Icons.face_retouching_natural_rounded, size: 16), label: Text('Face Swap + Edit')),
                      ButtonSegment(value: true, icon: Icon(Icons.movie_edit, size: 16), label: Text('Editor Only (No Swap)')),
                    ],
                    selected: {_editorOnlyNoSwap},
                    onSelectionChanged: _running ? null : (s) => setState(() => _editorOnlyNoSwap = s.first),
                  ),
                  const SizedBox(height: 10),
                  Wrap(
                    spacing: 8,
                    runSpacing: 6,
                    children: [
                      for (final fmt in [('mp4', 'MP4 H.264'), ('hevc', 'HEVC H.265'), ('gif', 'Animated GIF')])
                        ChoiceChip(
                          label: Text(fmt.$2, style: const TextStyle(fontSize: 11.5)),
                          selected: _exportFormat == fmt.$1,
                          onSelected: _running ? null : (_) => setState(() => _exportFormat = fmt.$1),
                        ),
                      FilterChip(
                        avatar: Icon(_livePreview ? Icons.visibility_rounded : Icons.visibility_off_rounded, size: 15),
                        label: const Text('Live Preview', style: TextStyle(fontSize: 11.5)),
                        selected: _livePreview,
                        onSelected: (v) {
                          _haptic();
                          setState(() => _livePreview = v);
                          EngineBridge.setVideoRuntimeFlags(livePreview: v);
                        },
                      ),
                      FilterChip(
                        avatar: const Icon(Icons.speed_rounded, size: 15),
                        label: const Text('Metrics', style: TextStyle(fontSize: 11.5)),
                        selected: _showMetrics,
                        onSelected: (v) {
                          _haptic();
                          setState(() => _showMetrics = v);
                          EngineBridge.setVideoRuntimeFlags(showMetrics: v);
                        },
                      ),
                      if (!_editorOnlyNoSwap)
                        FilterChip(
                          avatar: const Icon(Icons.face_rounded, size: 15),
                          label: const Text('Face Rec %', style: TextStyle(fontSize: 11.5)),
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
          const SizedBox(height: 10),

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
                          Text('Rendering · $_logicTag', style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13)),
                          const Spacer(),
                          Text(
                            '${(_progress * 100).toStringAsFixed(0)}% · ETA ${_etaSec.toStringAsFixed(0)}s',
                            style: TextStyle(fontWeight: FontWeight.w700, color: cs.primary, fontSize: 12.2),
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      ClipRRect(
                        borderRadius: BorderRadius.circular(999),
                        child: LinearProgressIndicator(value: _progress, minHeight: 7),
                      ),
                      const SizedBox(height: 8),
                    ],
                    if (_showMetrics)
                      Wrap(
                        spacing: 10,
                        runSpacing: 6,
                        children: [
                          _metricChip(cs, 'Avg', '${_avgMs.toStringAsFixed(0)} ms/f'),
                          _metricChip(cs, 'Speed', '${_fpsOut.toStringAsFixed(1)} fps'),
                          _metricChip(cs, 'Detect', '${_detectMs.toStringAsFixed(0)} ms'),
                          _metricChip(cs, 'Swap', '${_swapMs.toStringAsFixed(0)} ms'),
                          _metricChip(cs, 'Encode', '${_encodeMs.toStringAsFixed(0)} ms'),
                          if (_mode == 'adaptive_neural' && !_editorOnlyNoSwap)
                            _metricChip(cs, 'Keyframes', '${_keyframeRatio.toStringAsFixed(0)}%'),
                          if (_faceRecMetric && _baseMatchPct != null && _swapMatchPct != null)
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
            const SizedBox(height: 10),
          ],

          // 4. Primary Render / 2s Preview / Cancel / Gallery Row
          Row(
            children: [
              Expanded(
                flex: 3,
                child: FilledButton.icon(
                  onPressed: _running ? EngineBridge.cancelVideoSwap : (canRender ? () => _startSwap(snippet2s: false) : null),
                  icon: Icon(_running ? Icons.stop_rounded : Icons.movie_creation_rounded),
                  label: Text(_running
                      ? 'Cancel & Keep Partial'
                      : (_editorOnlyNoSwap ? 'Export Edited ${_exportFormat.toUpperCase()}' : 'Render Video Swap')),
                  style: FilledButton.styleFrom(
                    minimumSize: const Size.fromHeight(48),
                    backgroundColor: _running ? cs.error : null,
                    foregroundColor: _running ? cs.onError : null,
                  ),
                ),
              ),
              if (!_running && canRender) ...[
                const SizedBox(width: 8),
                FilledButton.tonalIcon(
                  onPressed: () => _startSwap(snippet2s: true),
                  icon: const Icon(Icons.preview_rounded, size: 18),
                  label: const Text('2s Test'),
                  style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
                ),
              ],
              if (hasOutput && !_running) ...[
                const SizedBox(width: 8),
                FilledButton.tonalIcon(
                  onPressed: widget.onOpenGallery,
                  icon: const Icon(Icons.collections_rounded, size: 18),
                  label: const Text('Vault'),
                  style: FilledButton.styleFrom(minimumSize: const Size(0, 48)),
                ),
              ],
            ],
          ),

          if (_statusMsg != null && _statusMsg!.isNotEmpty) ...[
            const SizedBox(height: 8),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
              decoration: BoxDecoration(
                color: cs.surfaceContainerHigh,
                borderRadius: BorderRadius.circular(12),
              ),
              child: Text(_statusMsg!, style: TextStyle(fontSize: 12.2, color: cs.onSurfaceVariant)),
            ),
          ],
          const SizedBox(height: 10),

          // 5. Multi-Source Video Identity Card (hidden if Editor-Only)
          if (!_editorOnlyNoSwap) ...[
            Card(
              child: Padding(
                padding: const EdgeInsets.all(13),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        const Expanded(
                          child: Text('Video Identity Sources', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
                        ),
                        if (_videoSources.isNotEmpty)
                          TextButton(
                            onPressed: _running
                                ? null
                                : () async {
                                    final m = await EngineBridge.clearVideoSources();
                                    if (mounted) _applyStatusMap(m);
                                  },
                            child: const Text('Use Studio'),
                          ),
                        FilledButton.tonalIcon(
                          onPressed: _running ? null : () => _pickSources(replace: false),
                          icon: const Icon(Icons.add_photo_alternate_rounded, size: 17),
                          label: const Text('Add'),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    if (_videoSources.isEmpty)
                      Text(
                        hasStudioSrc
                            ? 'Using Studio Fused Identity (${widget.studio.sources.length} frontal / ${widget.studio.sides.length} side)'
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
                                    border: Border.all(color: ok ? cs.primary : cs.error, width: 1.6),
                                  ),
                                  child: ClipRRect(
                                    borderRadius: BorderRadius.circular(10),
                                    child: File(p).existsSync() ? Image.file(File(p), fit: BoxFit.cover) : const Icon(Icons.face_rounded),
                                  ),
                                ),
                                Positioned(
                                  top: 2,
                                  right: 2,
                                  child: GestureDetector(
                                    onTap: _running
                                        ? null
                                        : () async {
                                            final m = await EngineBridge.removeVideoSource(s['id'].toString());
                                            if (mounted) _applyStatusMap(m);
                                          },
                                    child: Container(
                                      padding: const EdgeInsets.all(2),
                                      decoration: const BoxDecoration(color: Colors.black87, shape: BoxShape.circle),
                                      child: const Icon(Icons.close_rounded, size: 12, color: Colors.white),
                                    ),
                                  ),
                                ),
                              ],
                            );
                          },
                        ),
                      ),
                    const SizedBox(height: 8),
                    SingleChildScrollView(
                      scrollDirection: Axis.horizontal,
                      child: Row(
                        children: [
                          for (final df in [('single', 'Single Face'), ('dual_2person', 'Dual Faces'), ('cross_ab', 'Cross-Swap'), ('morph_ab', 'Morph Blend')])
                            Padding(
                              padding: const EdgeInsets.only(right: 6),
                              child: ChoiceChip(
                                label: Text(df.$2, style: const TextStyle(fontSize: 11.2)),
                                selected: _dualFaceMode == df.$1,
                                onSelected: _running ? null : (_) => setState(() => _dualFaceMode = df.$1),
                              ),
                            ),
                        ],
                      ),
                    ),
                  ],
                ),
              ),
            ),
            const SizedBox(height: 10),
          ],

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
                          Icon(Icons.content_cut_rounded, size: 17, color: cs.primary),
                          const SizedBox(width: 8),
                          const Text('Timeline, Trim, Cut & Freeze', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
                          const Spacer(),
                          Text('${_fmtDur(_trimStartMs)} → ${_fmtDur(_trimEndMs)}', style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700, color: cs.primary)),
                          Icon(_showTrimCuts ? Icons.expand_less_rounded : Icons.expand_more_rounded),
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
                          const Text('Scrub', style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w600)),
                          Expanded(
                            child: Slider(
                              value: _scrubMs.toDouble().clamp(0, _durationMs.toDouble()),
                              min: 0,
                              max: _durationMs.toDouble(),
                              onChanged: _running ? null : (v) => setState(() => _scrubMs = v.round()),
                              onChangeEnd: _running ? null : (v) => _scrubPreview(v.round()),
                            ),
                          ),
                          Text(_fmtDur(_scrubMs), style: TextStyle(fontSize: 11.2, color: cs.primary)),
                        ],
                      ),
                      Wrap(
                        spacing: 6,
                        runSpacing: 6,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          OutlinedButton.icon(
                            onPressed: _running ? null : () => _stepFrame(-1),
                            icon: const Icon(Icons.chevron_left_rounded, size: 17),
                            label: const Text('1f'),
                            style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                          ),
                          OutlinedButton.icon(
                            onPressed: _running ? null : () => _stepFrame(1),
                            icon: const Icon(Icons.chevron_right_rounded, size: 17),
                            label: const Text('1f'),
                            style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
                          ),
                          FilledButton.tonalIcon(
                            onPressed: _running ? null : _sendFrameToStudio,
                            icon: const Icon(Icons.photo_camera_back_rounded, size: 15),
                            label: const Text('Frame → Studio'),
                            style: FilledButton.styleFrom(visualDensity: VisualDensity.compact),
                          ),
                        ],
                      ),
                      const SizedBox(height: 6),
                      SingleChildScrollView(
                        scrollDirection: Axis.horizontal,
                        physics: const BouncingScrollPhysics(),
                        child: Row(
                          children: [
                            for (final sec in [0, 3, 5, 10, 15, 30])
                              if (sec == 0 || _durationMs > sec * 1000 - 400)
                                Padding(
                                  padding: const EdgeInsets.only(right: 6),
                                  child: ChoiceChip(
                                    label: Text(sec == 0 ? 'Full' : '${sec}s'),
                                    selected: sec == 0
                                        ? (_trimStartMs == 0 && _trimEndMs >= _durationMs - 200)
                                        : (_trimStartMs == 0 && (_trimEndMs - sec * 1000).abs() <= 450),
                                    onSelected: _running ? null : (_) => _applyTrimPresetSec(sec),
                                  ),
                                ),
                          ],
                        ),
                      ),
                      RangeSlider(
                        values: RangeValues(
                          _trimStartMs.toDouble().clamp(0, _durationMs.toDouble()),
                          _trimEndMs.toDouble().clamp(0, _durationMs.toDouble()),
                        ),
                        min: 0,
                        max: _durationMs.toDouble(),
                        onChanged: _running
                            ? null
                            : (rv) {
                                if (rv.end - rv.start < 400) return;
                                setState(() {
                                  _trimStartMs = rv.start.round();
                                  _trimEndMs = rv.end.round();
                                });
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
                                    final start = _scrubMs.clamp(_trimStartMs, (_trimEndMs - 500).clamp(0, _durationMs));
                                    final end = (start + 1500).clamp(start + 300, _trimEndMs);
                                    if (end > start + 200) {
                                      setState(() => _cutSegments.add((start, end)));
                                    }
                                  },
                            icon: const Icon(Icons.content_cut_rounded, size: 15),
                            label: Text('Cut 1.5s @ ${_fmtDur(_scrubMs)}'),
                          ),
                          OutlinedButton.icon(
                            onPressed: _running
                                ? null
                                : () => setState(() => _freezeAtMs = _freezeAtMs >= 0 ? -1 : _scrubMs),
                            icon: Icon(_freezeAtMs >= 0 ? Icons.ac_unit_rounded : Icons.pause_circle_outline_rounded, size: 15),
                            label: Text(_freezeAtMs >= 0 ? 'Freeze @ ${_fmtDur(_freezeAtMs)} (Clear)' : 'Freeze @ ${_fmtDur(_scrubMs)}'),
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
                                label: Text('Cut ${_fmtDur(_cutSegments[i].$1)}–${_fmtDur(_cutSegments[i].$2)}', style: const TextStyle(fontSize: 11)),
                                onDeleted: _running ? null : () => setState(() => _cutSegments.removeAt(i)),
                              ),
                          ],
                        ),
                      ],
                      const Divider(height: 18),
                      Row(
                        children: [
                          Icon(Icons.playlist_add_rounded, size: 16, color: cs.primary),
                          const SizedBox(width: 6),
                          Expanded(
                            child: Text(
                              _extraClips.isEmpty
                                  ? 'Multi-Clip Stitcher (Optional)'
                                  : 'Stitched Clips (+${_extraClips.length})',
                              style: const TextStyle(fontSize: 12.2, fontWeight: FontWeight.w700),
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
                            style: OutlinedButton.styleFrom(visualDensity: VisualDensity.compact),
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

          // 7. Canvas Aspect, Speed, Color Grade & Retro FX
          Card(
            child: Padding(
              padding: const EdgeInsets.all(13),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  InkWell(
                    onTap: () => setState(() => _showCanvasFx = !_showCanvasFx),
                    child: Row(
                      children: [
                        Icon(Icons.auto_awesome_mosaic_rounded, size: 17, color: cs.primary),
                        const SizedBox(width: 8),
                        const Text('Canvas, Speed, Color Grade & Retro FX', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
                        const Spacer(),
                        Icon(_showCanvasFx ? Icons.expand_less_rounded : Icons.expand_more_rounded),
                      ],
                    ),
                  ),
                  if (_showCanvasFx) ...[
                    const SizedBox(height: 10),
                    const Text('Aspect Ratio & Framing', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700)),
                    const SizedBox(height: 6),
                    Wrap(
                      spacing: 6,
                      runSpacing: 6,
                      children: [
                        for (final ar in ['orig', '9:16', '16:9', '1:1', '4:5'])
                          ChoiceChip(
                            label: Text(ar == 'orig' ? 'Original' : ar, style: const TextStyle(fontSize: 11.5)),
                            selected: _aspectRatio == ar,
                            onSelected: _running ? null : (_) => setState(() => _aspectRatio = ar),
                          ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      children: [
                        FilterChip(
                          label: const Text('Face Auto-Zoom'),
                          selected: _faceAutoZoom,
                          onSelected: _running ? null : (v) => setState(() => _faceAutoZoom = v),
                        ),
                        FilterChip(
                          label: const Text('Blurred Pad'),
                          selected: _blurredPad,
                          onSelected: _running ? null : (v) => setState(() => _blurredPad = v),
                        ),
                        ActionChip(
                          avatar: const Icon(Icons.rotate_right_rounded, size: 15),
                          label: Text('Rotate $_rotateDeg°'),
                          onPressed: _running ? null : () => setState(() => _rotateDeg = (_rotateDeg + 90) % 360),
                        ),
                        FilterChip(
                          label: const Text('Flip H'),
                          selected: _flipH,
                          onSelected: _running ? null : (v) => setState(() => _flipH = v),
                        ),
                        FilterChip(
                          label: const Text('Split Before/After'),
                          selected: _splitScreenBeforeAfter,
                          onSelected: _running ? null : (v) => setState(() => _splitScreenBeforeAfter = v),
                        ),
                      ],
                    ),
                    const Divider(height: 18),
                    Row(
                      children: [
                        const Expanded(child: Text('Playback Speed', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700))),
                        Text('${_speed.toStringAsFixed(2)}×', style: TextStyle(fontWeight: FontWeight.w700, color: cs.primary)),
                      ],
                    ),
                    Wrap(
                      spacing: 6,
                      children: [
                        for (final sp in [0.5, 1.0, 1.5, 2.0])
                          ChoiceChip(
                            label: Text('${sp}×'),
                            selected: (_speed - sp).abs() < 0.05,
                            onSelected: _running ? null : (_) => setState(() => _speed = sp),
                          ),
                        for (final rc in [('flat', 'Flat'), ('ease_in_out', 'Ease Ramp'), ('pulse', 'Bullet Time')])
                          ChoiceChip(
                            label: Text(rc.$2, style: const TextStyle(fontSize: 11)),
                            selected: _speedRampCurve == rc.$1,
                            onSelected: _running ? null : (_) => setState(() => _speedRampCurve = rc.$1),
                          ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    const Text('Playback Mode', style: TextStyle(fontSize: 12.2, fontWeight: FontWeight.w700)),
                    const SizedBox(height: 4),
                    Wrap(
                      spacing: 6,
                      children: [
                        for (final pm in [('normal', 'Normal'), ('reverse', 'Reverse ◀'), ('boomerang', 'Boomerang ⇄')])
                          ChoiceChip(
                            label: Text(pm.$2, style: const TextStyle(fontSize: 11.2)),
                            selected: _playbackMode == pm.$1,
                            onSelected: _running ? null : (_) => setState(() => _playbackMode = pm.$1),
                          ),
                      ],
                    ),
                    const Divider(height: 18),
                    const Text('Caption Overlay & Watermark', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700)),
                    const SizedBox(height: 6),
                    TextField(
                      controller: _captionCtrl,
                      enabled: !_running,
                      maxLength: 60,
                      decoration: InputDecoration(
                        isDense: true,
                        hintText: 'Add video text overlay (optional)...',
                        border: OutlineInputBorder(borderRadius: BorderRadius.circular(10)),
                        counterText: '',
                      ),
                    ),
                    const SizedBox(height: 6),
                    Wrap(
                      spacing: 6,
                      runSpacing: 6,
                      children: [
                        for (final cp in [('top', 'Top'), ('center', 'Center'), ('bottom', 'Bottom')])
                          ChoiceChip(
                            label: Text(cp.$2, style: const TextStyle(fontSize: 11.2)),
                            selected: _captionPosition == cp.$1,
                            onSelected: _running ? null : (_) => setState(() => _captionPosition = cp.$1),
                          ),
                        FilterChip(
                          label: const Text('TurboSwap Watermark', style: TextStyle(fontSize: 11.2)),
                          selected: _watermarkEnabled,
                          onSelected: _running ? null : (v) => setState(() => _watermarkEnabled = v),
                        ),
                      ],
                    ),
                    const Divider(height: 18),
                    const Text('Color LUT & Film FX', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700)),
                    const SizedBox(height: 6),
                    SingleChildScrollView(
                      scrollDirection: Axis.horizontal,
                      child: Row(
                        children: [
                          for (final p in [
                            ('none', 'Neutral'),
                            ('cinema', 'Cinema'),
                            ('golden', 'Golden'),
                            ('cyber', 'Cyber'),
                            ('vintage', 'Kodak'),
                            ('noir', 'Noir'),
                          ])
                            Padding(
                              padding: const EdgeInsets.only(right: 6),
                              child: ChoiceChip(
                                label: Text(p.$2, style: const TextStyle(fontSize: 11.2)),
                                selected: _gradePreset == p.$1,
                                onSelected: _running ? null : (_) => _applyGradePreset(p.$1),
                              ),
                            ),
                        ],
                      ),
                    ),
                    _slider(cs, 'VHS Retro', _vhsRetro, (v) => setState(() => _vhsRetro = v)),
                    _slider(cs, 'Film Halation Glow', _halation, (v) => setState(() => _halation = v)),
                    _slider(cs, 'Glitch FX', _glitchFx, (v) => setState(() => _glitchFx = v)),
                    _slider(cs, 'Ken Burns Zoom', _kenBurnsZoom, (v) => setState(() => _kenBurnsZoom = v)),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 10),

          // 8. Offline Audio Studio (BGM, Auto-Ducking, 3-Band EQ, Voice FX)
          Card(
            child: Padding(
              padding: const EdgeInsets.all(13),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  InkWell(
                    onTap: () => setState(() => _showAudio = !_showAudio),
                    child: Row(
                      children: [
                        Icon(Icons.graphic_eq_rounded, size: 17, color: cs.primary),
                        const SizedBox(width: 8),
                        const Text('Audio Studio, BGM Mix & Voice FX', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
                        const Spacer(),
                        Icon(_showAudio ? Icons.expand_less_rounded : Icons.expand_more_rounded),
                      ],
                    ),
                  ),
                  if (_showAudio) ...[
                    const SizedBox(height: 10),
                    _slider(cs, 'Original Audio Volume', _origAudioVol, (v) => setState(() => _origAudioVol = v), max: 1.5),
                    Row(
                      children: [
                        Expanded(
                          child: OutlinedButton.icon(
                            onPressed: _running ? null : _pickBgm,
                            icon: const Icon(Icons.music_note_rounded, size: 17),
                            label: Text(_bgmUri == null ? 'Pick BGM Audio Track' : 'BGM Track Loaded ✓'),
                          ),
                        ),
                        if (_bgmUri != null) ...[
                          const SizedBox(width: 6),
                          IconButton(
                            onPressed: _running ? null : () => setState(() => _bgmUri = null),
                            icon: const Icon(Icons.close_rounded, size: 18),
                          ),
                        ],
                      ],
                    ),
                    if (_bgmUri != null) ...[
                      _slider(cs, 'BGM Volume', _bgmVol, (v) => setState(() => _bgmVol = v)),
                      SwitchListTile(
                        contentPadding: EdgeInsets.zero,
                        title: const Text('Auto-Duck BGM Under Speech', style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600)),
                        value: _autoDucking,
                        onChanged: _running ? null : (v) => setState(() => _autoDucking = v),
                      ),
                    ],
                    _slider(cs, 'EQ Bass', _eqBass, (v) => setState(() => _eqBass = v), min: -1.0),
                    _slider(cs, 'EQ Mid', _eqMid, (v) => setState(() => _eqMid = v), min: -1.0),
                    _slider(cs, 'EQ Treble', _eqTreble, (v) => setState(() => _eqTreble = v), min: -1.0),
                    const SizedBox(height: 4),
                    Wrap(
                      spacing: 6,
                      children: [
                        for (final vf in [('none', 'Normal Voice'), ('deep', 'Deep'), ('chipmunk', 'High Pitch'), ('radio', 'Radio')])
                          ChoiceChip(
                            label: Text(vf.$2, style: const TextStyle(fontSize: 11.2)),
                            selected: _voiceFx == vf.$1,
                            onSelected: _running ? null : (_) => setState(() => _voiceFx = vf.$1),
                          ),
                      ],
                    ),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 10),

          // 9. Video Swap Engine & Quality Tuning Card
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
                        const Text('Swap Engine, Resolution & Tracking', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
                        const Spacer(),
                        Icon(_showEngine ? Icons.expand_less_rounded : Icons.expand_more_rounded),
                      ],
                    ),
                  ),
                  if (_showEngine) ...[
                    const SizedBox(height: 10),
                    SegmentedButton<String>(
                      segments: [
                        ButtonSegment(
                          value: 'adaptive_neural',
                          label: Text(widget.coreModelsReady ? 'Adaptive Neural' : 'Neural (Needs Models)'),
                        ),
                        const ButtonSegment(value: 'turbo_3d', label: Text('Turbo 3D (Fixed)')),
                      ],
                      selected: {_mode},
                      onSelectionChanged: _running ? null : (s) => setState(() => _mode = s.first),
                    ),
                    const SizedBox(height: 12),
                    if (_mode == 'adaptive_neural') ...[
                      Row(
                        children: [
                          const Expanded(child: Text('Neural Keyframe Interval', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600))),
                          Text(
                            _keyframeInterval == 1 ? 'Every frame (HQ)' : 'Every $_keyframeInterval frames',
                            style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: cs.primary),
                          ),
                        ],
                      ),
                      Slider(
                        value: _keyframeInterval.toDouble(),
                        min: 1,
                        max: 6,
                        divisions: 5,
                        onChanged: _running ? null : (v) => setState(() => _keyframeInterval = v.round()),
                      ),
                    ],
                    const Text('Output Resolution & FPS Cap', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w700)),
                    const SizedBox(height: 8),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      children: [
                        for (final r in [720, 1080, 1920])
                          ChoiceChip(
                            label: Text(r == 1920 ? 'Original' : '${r}p'),
                            selected: _maxResolution == r,
                            onSelected: _running ? null : (_) => setState(() => _maxResolution = r),
                          ),
                        for (final f in [15, 24, 0])
                          ChoiceChip(
                            label: Text(f == 0 ? 'Orig FPS' : '$f fps'),
                            selected: _fpsCap == f,
                            onSelected: _running ? null : (_) => setState(() => _fpsCap = f),
                          ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      children: [
                        FilterChip(
                          label: const Text('Keep Glasses/Hair'),
                          selected: _keepOcclusion,
                          onSelected: _running ? null : (v) => setState(() => _keepOcclusion = v),
                        ),
                        FilterChip(
                          label: const Text('Keyframe HD Restore'),
                          selected: _hdRestore256,
                          onSelected: _running ? null : (v) => setState(() => _hdRestore256 = v),
                        ),
                        FilterChip(
                          label: const Text('Optical Flow 5pt'),
                          selected: _opticalFlowTracking,
                          onSelected: _running ? null : (v) => setState(() => _opticalFlowTracking = v),
                        ),
                        FilterChip(
                          label: const Text('4-Tap Fast GLES'),
                          selected: _fast4TapShader,
                          onSelected: _running ? null : (v) => setState(() => _fast4TapShader = v),
                        ),
                        FilterChip(
                          label: const Text('Keep Partial on Cancel'),
                          selected: _keepPartialOnCancel,
                          onSelected: _running ? null : (v) => setState(() => _keepPartialOnCancel = v),
                        ),
                        FilterChip(
                          label: const Text('Blur Bystanders'),
                          selected: _privacyBlurBystanders,
                          onSelected: _running ? null : (v) => setState(() => _privacyBlurBystanders = v),
                        ),
                        FilterChip(
                          label: const Text('Portrait Bokeh'),
                          selected: _portraitBokeh,
                          onSelected: _running ? null : (v) => setState(() => _portraitBokeh = v),
                        ),
                        FilterChip(
                          label: const Text('ArcFace Re-Lock'),
                          selected: _identityReLock,
                          onSelected: _running ? null : (v) => setState(() => _identityReLock = v),
                        ),
                      ],
                    ),
                    if (_portraitBokeh)
                      _slider(cs, 'Portrait Bokeh Strength', _bokehStrength, (v) => setState(() => _bokehStrength = v)),
                  ],
                  const Divider(height: 18),
                  InkWell(
                    borderRadius: BorderRadius.circular(10),
                    onTap: () => setState(() => _showTuning = !_showTuning),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(vertical: 4),
                      child: Row(
                        children: [
                          Icon(Icons.tune_rounded, size: 17, color: cs.primary),
                          const SizedBox(width: 8),
                          const Text('Blend, Mask Expand & Anti-Mosaic', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w700)),
                          const Spacer(),
                          Icon(_showTuning ? Icons.expand_less_rounded : Icons.expand_more_rounded),
                        ],
                      ),
                    ),
                  ),
                  if (_showTuning) ...[
                    _slider(cs, 'Anti-Mosaic Smoothing', _antiMosaic, (v) => setState(() => _antiMosaic = v)),
                    _slider(cs, 'Identity Blend', _identityBlend, (v) => setState(() => _identityBlend = v), min: 0.35),
                    _slider(cs, 'Skin Color Match', _skinMatch, (v) => setState(() => _skinMatch = v)),
                    _slider(cs, '3D Relight Match', _relight, (v) => setState(() => _relight = v)),
                    _slider(cs, 'Edge Feather', _feather, (v) => setState(() => _feather = v), min: 0.15),
                    _slider(cs, 'Mask Expand / Shrink', _maskExpand, (v) => setState(() => _maskExpand = v), min: -0.25, max: 0.25),
                  ],
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }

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
            TextSpan(text: value, style: TextStyle(fontWeight: FontWeight.w800, color: cs.primary)),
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
  }) {
    return Column(
      children: [
        Row(
          children: [
            Expanded(child: Text(label, style: const TextStyle(fontSize: 12.2, fontWeight: FontWeight.w600))),
            Text('${(val * 100).round()}%', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: cs.primary)),
          ],
        ),
        Slider(value: val.clamp(min, max), min: min, max: max, onChanged: _running ? null : onChanged),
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
