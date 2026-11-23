import 'dart:async';
import 'dart:io';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';

class VideoSwapScreen extends StatefulWidget {
  final AppSettingsModel settings;
  final StudioSnapshot studio;
  final bool coreModelsReady;
  final VoidCallback onVaultUpdated;
  final VoidCallback onOpenGallery;

  const VideoSwapScreen({
    super.key,
    required this.settings,
    required this.studio,
    required this.coreModelsReady,
    required this.onVaultUpdated,
    required this.onOpenGallery,
  });

  @override
  State<VideoSwapScreen> createState() => _VideoSwapScreenState();
}

class _VideoSwapScreenState extends State<VideoSwapScreen> {
  StreamSubscription<Map<dynamic, dynamic>>? _sub;

  // Video state
  String? _thumbPath;
  String? _livePreviewPath;
  String? _outputPath;
  int _vidW = 0;
  int _vidH = 0;
  int _durationMs = 0;
  double _vidFps = 30.0;
  bool _hasAudio = false;

  // Trim window (ms)
  int _trimStartMs = 0;
  int _trimEndMs = 0;

  // Multi-source list dedicated to Video tab
  List<Map<String, dynamic>> _videoSources = const [];

  // Render controls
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
  bool _showTuning = false;

  late double _identityBlend;
  late double _skinMatch;
  late double _relight;
  late double _feather;
  late double _antiMosaic;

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

    _refreshStatus();
  }

  Future<void> _refreshStatus() async {
    final m = await EngineBridge.getVideoStatus();
    if (!mounted) return;
    _applyStatusMap(m);
  }

  void _applyStatusMap(Map<dynamic, dynamic> m) {
    final vid = m['video'] as Map<dynamic, dynamic>?;
    final rawSrcs = (m['videoSources'] as List<dynamic>? ?? const [])
        .map((e) => Map<String, dynamic>.from(e as Map))
        .toList();
    setState(() {
      _running = m['running'] == true;
      _videoSources = rawSrcs;
      _outputPath = m['outputPath']?.toString();
      if (vid != null) {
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
      }
    });
  }

  @override
  void dispose() {
    _sub?.cancel();
    super.dispose();
  }

  void _haptic() {
    if (widget.settings.hapticsEnabled) HapticFeedback.selectionClick();
  }

  Future<void> _pickVideo() async {
    if (_running) return;
    final res = await EngineBridge.pickVideo();
    if (!mounted || res['cancelled'] == true) return;
    if (res['ready'] == true) {
      setState(() {
        _vidW = (res['width'] as num?)?.toInt() ?? 0;
        _vidH = (res['height'] as num?)?.toInt() ?? 0;
        _durationMs = (res['durationMs'] as num?)?.toInt() ?? 0;
        _vidFps = (res['fps'] as num?)?.toDouble() ?? 30.0;
        _hasAudio = res['hasAudio'] == true;
        _thumbPath = res['thumbPath']?.toString();
        _trimStartMs = 0;
        _trimEndMs = _durationMs;
        _livePreviewPath = null;
        _outputPath = null;
        _savedPartialFlag = false;
        _progress = 0.0;
        _statusMsg = null;
      });
    } else {
      setState(() => _statusMsg = res['error']?.toString() ?? 'Could not inspect video');
    }
  }

  Future<void> _pickSources({bool replace = false}) async {
    if (_running) return;
    final res = await EngineBridge.pickVideoSources(multiple: true, replace: replace);
    if (!mounted || res['cancelled'] == true) return;
    _applyStatusMap(res);
  }

  Future<void> _startSwap() async {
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
      _statusMsg = 'Starting video swap pipeline...';
    });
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
        SnackBar(content: Text(res['error']?.toString() ?? 'Could not open video player')),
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

    final previewFile = (_livePreview && _livePreviewPath != null && File(_livePreviewPath!).existsSync())
        ? _livePreviewPath
        : (_thumbPath != null && File(_thumbPath!).existsSync() ? _thumbPath : null);
    final hasOutput = _outputPath != null && File(_outputPath!).existsSync();

    return Scaffold(
      appBar: AppBar(
        title: const Text('Video Swap'),
        actions: [
          if (hasVideo)
            Padding(
              padding: const EdgeInsets.only(right: 12),
              child: Center(
                child: Container(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                  decoration: BoxDecoration(
                    color: cs.primary.withValues(alpha: 0.14),
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text(
                    '${_vidW}×$_vidH · ${_fmtDur(_trimEndMs - _trimStartMs)}',
                    style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700, color: cs.primary),
                  ),
                ),
              ),
            ),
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
                                      'MP4 / MOV · Trim ready · Saves inside App Gallery',
                                      style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
                                    ),
                                  ],
                                ),
                              ),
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
                                              ? (_savedPartialFlag ? 'Partial MP4 Saved' : 'Swapped MP4 Ready')
                                              : '${_vidFps.toStringAsFixed(0)} fps · ${_hasAudio ? 'Audio' : 'Silent'}'),
                                      style: const TextStyle(color: Colors.white, fontSize: 11.2, fontWeight: FontWeight.w700),
                                    ),
                                  ),
                                ),
                                if (hasOutput && !_running)
                                  Center(
                                    child: FilledButton.icon(
                                      onPressed: _playOutput,
                                      icon: const Icon(Icons.play_arrow_rounded),
                                      label: Text(_savedPartialFlag ? 'Play Partial MP4' : 'Play Video'),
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

          // 2. Live Toggle Bar (Works even while generating!)
          Card(
            child: Padding(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
              child: Wrap(
                spacing: 8,
                runSpacing: 6,
                children: [
                  FilterChip(
                    avatar: Icon(_livePreview ? Icons.visibility_rounded : Icons.visibility_off_rounded, size: 16),
                    label: const Text('Live Preview'),
                    selected: _livePreview,
                    onSelected: (v) {
                      _haptic();
                      setState(() => _livePreview = v);
                      EngineBridge.setVideoRuntimeFlags(livePreview: v);
                    },
                  ),
                  FilterChip(
                    avatar: const Icon(Icons.speed_rounded, size: 16),
                    label: const Text('Live Metrics'),
                    selected: _showMetrics,
                    onSelected: (v) {
                      _haptic();
                      setState(() => _showMetrics = v);
                      EngineBridge.setVideoRuntimeFlags(showMetrics: v);
                    },
                  ),
                  FilterChip(
                    avatar: const Icon(Icons.face_retouching_natural_rounded, size: 16),
                    label: const Text('Face Rec %'),
                    selected: _faceRecMetric,
                    onSelected: (v) {
                      _haptic();
                      setState(() => _faceRecMetric = v);
                      EngineBridge.setVideoRuntimeFlags(faceRecMetric: v);
                    },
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
                          Text(
                            'Rendering · $_logicTag',
                            style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 13),
                          ),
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
                          if (_mode == 'adaptive_neural')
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

          // 4. Primary Render / Cancel / Open Gallery Row
          Row(
            children: [
              Expanded(
                flex: 3,
                child: FilledButton.icon(
                  onPressed: _running
                      ? EngineBridge.cancelVideoSwap
                      : (hasVideo && hasAnySource ? _startSwap : null),
                  icon: Icon(_running ? Icons.stop_rounded : Icons.movie_creation_rounded),
                  label: Text(_running ? 'Cancel & Keep Partial' : 'Render Video Swap'),
                  style: FilledButton.styleFrom(
                    minimumSize: const Size.fromHeight(48),
                    backgroundColor: _running ? cs.error : null,
                    foregroundColor: _running ? cs.onError : null,
                  ),
                ),
              ),
              if (hasOutput && !_running) ...[
                const SizedBox(width: 8),
                Expanded(
                  flex: 2,
                  child: FilledButton.tonalIcon(
                    onPressed: widget.onOpenGallery,
                    icon: const Icon(Icons.collections_rounded, size: 18),
                    label: const Text('Gallery'),
                    style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(48)),
                  ),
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
                          'Video Identity Sources (Multi-Source)',
                          style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800),
                        ),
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
                ],
              ),
            ),
          ),
          const SizedBox(height: 10),

          // 6. Trim Video Card
          if (hasVideo && _durationMs > 800) ...[
            Card(
              child: Padding(
                padding: const EdgeInsets.all(13),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        const Text('Trim Clip', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
                        const Spacer(),
                        Text(
                          '${_fmtDur(_trimStartMs)} → ${_fmtDur(_trimEndMs)}',
                          style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: cs.primary),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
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
                  ],
                ),
              ),
            ),
            const SizedBox(height: 10),
          ],

          // 7. Engine Mode & Quality Tuning Card
          Card(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text('Video Engine Mode', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
                  const SizedBox(height: 8),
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
                        const Expanded(
                          child: Text('Neural Keyframe Interval', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                        ),
                        Text(
                          _keyframeInterval == 1
                              ? 'Every frame (HQ)'
                              : 'Every $_keyframeInterval frames',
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
                        label: const Text('Keep Partial on Cancel'),
                        selected: _keepPartialOnCancel,
                        onSelected: _running ? null : (v) => setState(() => _keepPartialOnCancel = v),
                      ),
                    ],
                  ),
                  const SizedBox(height: 4),
                  InkWell(
                    borderRadius: BorderRadius.circular(10),
                    onTap: () => setState(() => _showTuning = !_showTuning),
                    child: Padding(
                      padding: const EdgeInsets.symmetric(vertical: 6),
                      child: Row(
                        children: [
                          Icon(Icons.tune_rounded, size: 17, color: cs.primary),
                          const SizedBox(width: 8),
                          const Text('Blend & Anti-Mosaic Tuning', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w700)),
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

  Widget _slider(ColorScheme cs, String label, double val, ValueChanged<double> onChanged, {double min = 0.0}) {
    return Column(
      children: [
        Row(
          children: [
            Expanded(child: Text(label, style: const TextStyle(fontSize: 12.2, fontWeight: FontWeight.w600))),
            Text('${(val * 100).round()}%', style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: cs.primary)),
          ],
        ),
        Slider(value: val.clamp(min, 1.0), min: min, max: 1.0, onChanged: _running ? null : onChanged),
      ],
    );
  }
}
