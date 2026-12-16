import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../services/engine_bridge.dart';
import '../widgets/result_details_sheet.dart';
import '../widgets/sectioned_workspace.dart';
import '../widgets/paint_gesture_surface.dart';
import '../widgets/zoom_lightbox.dart';

class _HistoryEntry {
  final int targetIndex;
  final String resultPath;
  final SwapTelemetry? telemetry;
  final bool hdRestore;
  final bool keepOcclusion;
  final bool swapAllFaces;
  final double identityBlend;
  final double antiMosaic;
  final double skinMatch;
  final double relight;
  final double feather;
  final double restoreStrength;

  const _HistoryEntry({
    required this.targetIndex,
    required this.resultPath,
    required this.telemetry,
    required this.hdRestore,
    required this.keepOcclusion,
    required this.swapAllFaces,
    required this.identityBlend,
    required this.antiMosaic,
    required this.skinMatch,
    required this.relight,
    required this.feather,
    required this.restoreStrength,
  });
}

class StudioScreen extends StatefulWidget {
  final AppSettingsModel settings;
  final StudioSnapshot studio;
  final EngineCapabilities capabilities;
  final bool coreModelsReady;
  final ValueChanged<StudioSnapshot> onStudioChanged;
  final VoidCallback onOpenModelsHub;
  final VoidCallback onVaultUpdated;
  final Future<void> Function(Map<String, dynamic> patch)? onUpdateSettings;
  final ValueChanged<bool>? onTabSwipeLockChanged;

  const StudioScreen({
    super.key,
    required this.settings,
    required this.studio,
    required this.capabilities,
    required this.coreModelsReady,
    required this.onStudioChanged,
    required this.onOpenModelsHub,
    required this.onVaultUpdated,
    this.onUpdateSettings,
    this.onTabSwipeLockChanged,
  });

  @override
  State<StudioScreen> createState() => StudioScreenState();
}

class StudioScreenState extends State<StudioScreen> {
  final TransformationController _zoomCtrl = TransformationController();
  final ValueNotifier<double> _splitNotifier = ValueNotifier<double>(0.5);

  late bool _hdRestore;
  late bool _keepOcclusion;
  late double _identityBlend;
  late double _antiMosaic;
  late double _skinMatch;
  late double _relight;
  late double _feather;
  late double _restoreStrength;
  late double _maskExpand;
  late double _gazePreserve;

  bool _swapAllFaces = false;
  bool _upscale4x = false;
  String _batchMode = 'fused';
  String _activePreset = 'balanced';
  List<double> _sourceWeights = [];

  bool _busy = false;
  String? _statusMsg;
  bool _splitCompare = true; // overwritten from settings in initState
  bool _peekOriginal = false;
  bool _showTuning = false;
  bool _showTelemetry = false;

  // 3-point rescue state
  bool _rescueMode = false;
  final List<Offset> _rescuePts = [];

  // Touch-up brush mode
  bool _brushMode = false;
  int _brushType = 0; // 0=restore orig, 1=erase/soften
  double _brushRadius = 36.0;
  Offset? _brushCursorLocal;
  Offset? _lastBrushStrokeLocal;
  int _lastBrushTickMs = 0;
  bool _brushBusy = false;

  void _syncSwipeLock() {
    widget.onTabSwipeLockChanged?.call(
      _brushMode || _rescueMode || _splitCompare,
    );
  }

  // Pro Color Grade 24-float vector
  final List<double> _gradeParams = List<double>.filled(24, 0.0);
  String _activeGradePreset = 'none';

  // Undo / Redo history stack
  final List<_HistoryEntry> _history = [];
  int _historyCursor = -1;

  final Map<int, String> _activeResultByTarget = {};
  final Map<int, Map<String, dynamic>> _activeMetaByTarget = {};
  SwapTelemetry? _lastTelemetry;
  SwapTelemetry? _wallTimedTelemetry;
  int? _wallTimeMs;

  void applyReuseRecipe(Map<String, dynamic> meta) {
    final s = meta['settings'] is Map
        ? (meta['settings'] as Map)
        : const <dynamic, dynamic>{};
    if (!mounted) return;
    setState(() {
      _activePreset = 'custom';
      _hdRestore = s['hdRestore'] is bool ? s['hdRestore'] as bool : _hdRestore;
      _keepOcclusion = s['keepOcclusion'] is bool
          ? s['keepOcclusion'] as bool
          : _keepOcclusion;
      _swapAllFaces = s['swapAllFaces'] is bool
          ? s['swapAllFaces'] as bool
          : _swapAllFaces;
      _upscale4x = s['upscale4x'] is bool ? s['upscale4x'] as bool : _upscale4x;
      _identityBlend =
          (s['identityBlend'] as num?)?.toDouble() ?? _identityBlend;
      _skinMatch = (s['skinMatch'] as num?)?.toDouble() ?? _skinMatch;
      _relight = (s['relight'] as num?)?.toDouble() ?? _relight;
      _feather = (s['feather'] as num?)?.toDouble() ?? _feather;
      _antiMosaic = (s['antiMosaic'] as num?)?.toDouble() ?? _antiMosaic;
      _restoreStrength =
          (s['restoreStrength'] as num?)?.toDouble() ?? _restoreStrength;
      _maskExpand = (s['maskExpand'] as num?)?.toDouble() ?? _maskExpand;
      _gazePreserve = (s['gazePreserve'] as num?)?.toDouble() ?? _gazePreserve;
      _activeGradePreset = s['gradePreset']?.toString() ?? 'none';
      _showTuning = true;
      _statusMsg = 'Loaded settings from generation recipe';
    });
  }

  Map<String, dynamic> _currentOrFallbackMeta(int activeIdx) {
    final existing = _activeMetaByTarget[activeIdx];
    if (existing != null) return existing;
    return {
      'kind': 'photo',
      'operation': 'swap',
      'models': {
        'swapper': widget.settings.activeSwapper,
        'masker': widget.settings.activeMasker,
        'restorer': _hdRestore ? widget.settings.activeRestorer : 'Off',
        'upscaler': _upscale4x ? 'SPAN 4×' : 'Off',
      },
      'settings': {
        'identityBlend': _identityBlend,
        'skinMatch': _skinMatch,
        'relight': _relight,
        'feather': _feather,
        'antiMosaic': _antiMosaic,
        'restoreStrength': _restoreStrength,
        'maskExpand': _maskExpand,
        'gazePreserve': _gazePreserve,
        'hdRestore': _hdRestore,
        'keepOcclusion': _keepOcclusion,
        'swapAllFaces': _swapAllFaces,
        'upscale4x': _upscale4x,
        'gradePreset': _activeGradePreset,
      },
    };
  }

  Future<void> _saveRecipeFromMeta(
    String name,
    Map<String, dynamic> meta,
  ) async {
    final s = meta['settings'] is Map
        ? (meta['settings'] as Map)
        : const <dynamic, dynamic>{};
    final recipes = _parseRecipes();
    final updated = [
      ...recipes,
      {
        'name': name,
        'skinMatch': (s['skinMatch'] as num?)?.toDouble() ?? _skinMatch,
        'relight': (s['relight'] as num?)?.toDouble() ?? _relight,
        'feather': (s['feather'] as num?)?.toDouble() ?? _feather,
        'antiMosaic': (s['antiMosaic'] as num?)?.toDouble() ?? _antiMosaic,
        'restoreStrength':
            (s['restoreStrength'] as num?)?.toDouble() ?? _restoreStrength,
        'identityBlend':
            (s['identityBlend'] as num?)?.toDouble() ?? _identityBlend,
        'maskExpand': (s['maskExpand'] as num?)?.toDouble() ?? _maskExpand,
        'gazePreserve':
            (s['gazePreserve'] as num?)?.toDouble() ?? _gazePreserve,
        'hdRestore': s['hdRestore'] != false,
        'keepOcclusion': s['keepOcclusion'] != false,
        'gradePreset': s['gradePreset']?.toString() ?? _activeGradePreset,
        'gradeParams': List<double>.from(_gradeParams),
      },
    ];
    await _saveRecipes(updated);
  }

  Future<void> _promptSaveRecipeFromMeta(Map<String, dynamic> meta) async {
    final ctrl = TextEditingController();
    final name = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Save as Studio Recipe'),
        content: TextField(
          controller: ctrl,
          autofocus: true,
          decoration: const InputDecoration(
            labelText: 'Recipe Name',
            hintText: 'e.g. Soft Portrait Look',
            border: OutlineInputBorder(),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, ctrl.text.trim()),
            child: const Text('Save'),
          ),
        ],
      ),
    );
    ctrl.dispose();
    if (name == null || name.isEmpty) return;
    await _saveRecipeFromMeta(name, meta);
    if (!mounted) return;
    ScaffoldMessenger.of(context)
        .showSnackBar(SnackBar(content: Text('Saved recipe "$name"')));
  }

  void _openResultDetails(int activeIdx, String? resultPath) {
    final meta = _currentOrFallbackMeta(activeIdx);
    final models = meta['models'] is Map ? meta['models'] as Map : const {};
    final op = meta['operation']?.toString() ?? 'swap';
    ResultDetailsSheet.show(
      context,
      title: 'Studio ${op == 'enhance' ? 'Enhance' : 'Swap'} Result',
      subtitle:
          '${models['swapper'] ?? widget.settings.activeSwapper} · ${models['restorer'] ?? 'No Restorer'}',
      type: 'photo',
      meta: meta,
      onSaveAsPreset: (m) => _promptSaveRecipeFromMeta(m),
    );
  }

  @override
  void initState() {
    super.initState();
    _syncFromSettingsDefaults();
  }

  @override
  void didUpdateWidget(covariant StudioScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.studio.sources.length != _sourceWeights.length) {
      _sourceWeights = List<double>.filled(widget.studio.sources.length, 1.0);
    }
  }

  void _syncFromSettingsDefaults() {
    final s = widget.settings;
    _hdRestore = s.defaultHdRestore;
    _keepOcclusion = s.defaultKeepOcclusion;
    _identityBlend = s.defaultIdentityBlend;
    // A fresh swap opens in whatever the master switch says, so turning split off is a
    // preference that survives a render rather than a mode you re-toggle every time.
    _splitCompare = widget.settings.studioSplitCompare;
    _antiMosaic = s.defaultAntiMosaic;
    _skinMatch = s.defaultSkinMatch;
    _relight = s.defaultRelight;
    _feather = s.defaultFeather;
    _restoreStrength = s.defaultRestoreStrength;
    _maskExpand = s.defaultMaskExpand;
    _gazePreserve = s.defaultGazePreserve;
  }

  @override
  void dispose() {
    _zoomCtrl.dispose();
    _splitNotifier.dispose();
    super.dispose();
  }

  void _haptic() {
    HapticFeedback.selectionClick();
  }

  void _applyQuickPreset(String preset) {
    _haptic();
    setState(() {
      _activePreset = preset;
      switch (preset) {
        case 'natural':
          _hdRestore = true;
          _keepOcclusion = true;
          _identityBlend = 0.92;
          _skinMatch = 0.97;
          _relight = 0.92;
          _feather = 0.84;
          _antiMosaic = 0.72;
          _restoreStrength = 0.58;
          _maskExpand = -0.02;
          _gazePreserve = 0.25;
          break;
        case 'crisp':
          _hdRestore = true;
          _keepOcclusion = true;
          _identityBlend = 1.0;
          _skinMatch = 0.90;
          _relight = 0.82;
          _feather = 0.74;
          _antiMosaic = 0.55;
          _restoreStrength = 0.88;
          _maskExpand = 0.0;
          _gazePreserve = 0.15;
          break;
        case 'identity':
          _hdRestore = true;
          _keepOcclusion = false;
          _identityBlend = 1.0;
          _skinMatch = 0.86;
          _relight = 0.78;
          _feather = 0.72;
          _antiMosaic = 0.60;
          _restoreStrength = 0.76;
          _maskExpand = 0.04;
          _gazePreserve = 0.0;
          break;
        default:
          _syncFromSettingsDefaults();
      }
    });
  }

  bool get _canUndo => _historyCursor > 0;
  bool get _canRedo =>
      _historyCursor >= 0 && _historyCursor < _history.length - 1;

  void _applyHistoryEntry(_HistoryEntry e) {
    setState(() {
      _activeResultByTarget[e.targetIndex] = e.resultPath;
      _lastTelemetry = e.telemetry;
      _hdRestore = e.hdRestore;
      _keepOcclusion = e.keepOcclusion;
      _swapAllFaces = e.swapAllFaces;
      _identityBlend = e.identityBlend;
      _antiMosaic = e.antiMosaic;
      _skinMatch = e.skinMatch;
      _relight = e.relight;
      _feather = e.feather;
      _restoreStrength = e.restoreStrength;
    });
    if (e.targetIndex != widget.studio.activeTargetIndex) {
      EngineBridge.selectTargetIndex(e.targetIndex)
          .then(widget.onStudioChanged);
    }
  }

  void _undo() {
    if (!_canUndo) return;
    _historyCursor--;
    _applyHistoryEntry(_history[_historyCursor]);
  }

  void _redo() {
    if (!_canRedo) return;
    _historyCursor++;
    _applyHistoryEntry(_history[_historyCursor]);
  }

  void _pushHistory(int activeIdx, String path, SwapTelemetry? tel) {
    if (path.isEmpty) return;
    if (_historyCursor < _history.length - 1) {
      _history.removeRange(_historyCursor + 1, _history.length);
    }
    _history.add(
      _HistoryEntry(
        targetIndex: activeIdx,
        resultPath: path,
        telemetry: tel,
        hdRestore: _hdRestore,
        keepOcclusion: _keepOcclusion,
        swapAllFaces: _swapAllFaces,
        identityBlend: _identityBlend,
        antiMosaic: _antiMosaic,
        skinMatch: _skinMatch,
        relight: _relight,
        feather: _feather,
        restoreStrength: _restoreStrength,
      ),
    );
    _historyCursor = _history.length - 1;
    _activeResultByTarget[activeIdx] = path;
  }

  Future<void> _pickImages(
    String role, {
    bool multiple = true,
    bool replace = false,
  }) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _statusMsg = 'Analyzing ${role == 'side' ? 'side face' : role}...';
    });
    try {
      final res = await EngineBridge.pickAndAnalyzeImages(
        role,
        multiple: multiple,
        replace: replace,
      );
      if (res['cancelled'] == true) {
        setState(() => _statusMsg = null);
        return;
      }
      if (!mounted) return;
      final snap = StudioSnapshot.fromMap(res);
      widget.onStudioChanged(snap);
      setState(() {
        if (role == 'target') {
          _rescuePts.clear();
          // Never force users into manual placement. It remains available when
          // automatic alignment could not produce valid landmarks.
          _rescueMode = false;
        }
        _statusMsg =
            res['error']?.toString() ??
            (role == 'target' && snap.activeTarget?.needsManualRescue == true
                ? 'Face alignment was not found. Try a clearer or closer photo, or use 3-Pt Rescue.'
                : null);
      });
      if (role == 'target') _syncSwipeLock();
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _pasteClipboard(String role) async {
    if (_busy) return;
    _haptic();
    final res = await EngineBridge.pasteClipboardImage(role);
    if (!mounted) return;
    if (res['ok'] == true && res['snapshot'] is Map) {
      widget.onStudioChanged(StudioSnapshot.fromMap(res['snapshot'] as Map));
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Pasted clipboard image to $role')),
      );
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(res['error']?.toString() ?? 'No clipboard image'),
        ),
      );
    }
  }

  Future<void> _generateSingle() async {
    if (_busy) return;
    final activeIdx = widget.studio.activeTargetIndex;
    setState(() {
      _busy = true;
      _statusMsg = _swapAllFaces
          ? 'Swapping all faces...'
          : 'Generating neural swap...';
    });
    final wallClock = Stopwatch()..start();
    try {
      final res = await EngineBridge.generate(
        hdRestore: _hdRestore,
        keepOcclusion: _keepOcclusion,
        identityBlend: _identityBlend,
        skinMatch: _skinMatch,
        relight: _relight,
        feather: _feather,
        antiMosaic: _antiMosaic,
        restoreStrength: _restoreStrength,
        swapAllFaces: _swapAllFaces,
        upscale4x: _upscale4x,
        maskExpand: _maskExpand,
        gazePreserve: _gazePreserve,
        sourceWeights: _sourceWeights,
        targetIndex: activeIdx,
      );
      wallClock.stop();
      if (!mounted) return;
      if (res['ok'] == true) {
        final path = res['resultPath']?.toString() ?? '';
        final tel = res['telemetry'] is Map
            ? SwapTelemetry.fromMap(res['telemetry'] as Map<dynamic, dynamic>)
            : null;
        if (res['snapshot'] is Map) {
          widget.onStudioChanged(
            StudioSnapshot.fromMap(res['snapshot'] as Map<dynamic, dynamic>),
          );
        }
        if (res['meta'] is Map) {
          _activeMetaByTarget[activeIdx] = Map<String, dynamic>.from(
            res['meta'] as Map,
          );
        }
        _pushHistory(activeIdx, path, tel);
        setState(() {
          _lastTelemetry = tel;
          _wallTimedTelemetry = tel;
          _wallTimeMs = wallClock.elapsedMilliseconds;
          _statusMsg = null;
        });
        widget.onVaultUpdated();
      } else {
        setState(() => _statusMsg = res['error']?.toString() ?? 'Swap failed');
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _autoCrossSwap() async {
    if (_busy) return;
    _haptic();
    final activeIdx = widget.studio.activeTargetIndex;
    setState(() {
      _busy = true;
      _statusMsg = 'Cross-swapping faces inside group photo...';
    });
    try {
      final res = await EngineBridge.autoCrossSwap(
        hdRestore: _hdRestore,
        keepOcclusion: _keepOcclusion,
        identityBlend: _identityBlend,
        skinMatch: _skinMatch,
        relight: _relight,
        feather: _feather,
        antiMosaic: _antiMosaic,
        restoreStrength: _restoreStrength,
        maskExpand: _maskExpand,
        gazePreserve: _gazePreserve,
        targetIndex: activeIdx,
      );
      if (!mounted) return;
      if (res['ok'] == true) {
        final path = res['resultPath']?.toString() ?? '';
        if (res['snapshot'] is Map) {
          widget.onStudioChanged(
            StudioSnapshot.fromMap(res['snapshot'] as Map<dynamic, dynamic>),
          );
        }
        if (res['meta'] is Map) {
          _activeMetaByTarget[activeIdx] = Map<String, dynamic>.from(
            res['meta'] as Map,
          );
        }
        _pushHistory(activeIdx, path, _lastTelemetry);
        setState(() => _statusMsg = 'Cross-swapped faces in group photo');
        widget.onVaultUpdated();
      } else {
        setState(
          () => _statusMsg = res['error']?.toString() ?? 'Cross-swap failed',
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _chainResultAsTarget() async {
    if (_busy) return;
    _haptic();
    final activeIdx = widget.studio.activeTargetIndex;
    setState(() {
      _busy = true;
      _statusMsg = 'Promoting result to new editable target...';
    });
    try {
      final res = await EngineBridge.chainTargetFromResult(activeIdx);
      if (!mounted) return;
      if (res['ok'] == true && res['snapshot'] is Map) {
        _activeResultByTarget.remove(activeIdx);
        widget.onStudioChanged(
          StudioSnapshot.fromMap(res['snapshot'] as Map<dynamic, dynamic>),
        );
        setState(
          () => _statusMsg =
              'Result promoted — pick another source or face to swap again!',
        );
      } else {
        setState(() => _statusMsg = res['error']?.toString() ?? 'Chain failed');
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _generateBatch() async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _statusMsg =
          'Running batch swap (${widget.studio.targets.length} targets)...';
    });
    try {
      final res = await EngineBridge.generateBatch(
        batchMode: _batchMode,
        hdRestore: _hdRestore,
        keepOcclusion: _keepOcclusion,
        identityBlend: _identityBlend,
        skinMatch: _skinMatch,
        relight: _relight,
        feather: _feather,
        antiMosaic: _antiMosaic,
        restoreStrength: _restoreStrength,
        swapAllFaces: _swapAllFaces,
        upscale4x: _upscale4x,
        maskExpand: _maskExpand,
        gazePreserve: _gazePreserve,
      );
      if (res['snapshot'] is Map) {
        final snap = StudioSnapshot.fromMap(
          res['snapshot'] as Map<dynamic, dynamic>,
        );
        widget.onStudioChanged(snap);
        for (final t in snap.targets) {
          if (t.resultPath != null) {
            _activeResultByTarget[t.index] = t.resultPath!;
          }
        }
      }
      final tel = res['telemetry'] is Map
          ? SwapTelemetry.fromMap(res['telemetry'] as Map<dynamic, dynamic>)
          : _lastTelemetry;
      final processed = (res['processed'] as num?)?.toInt() ?? 0;
      final total = (res['total'] as num?)?.toInt() ?? 0;
      final ms = ((res['batchMs'] as num?)?.toDouble() ?? 0) / 1000.0;
      setState(() {
        _lastTelemetry = tel;
        _statusMsg =
            'Batch complete: $processed/$total in ${ms.toStringAsFixed(2)}s';
      });
      if (processed > 0) widget.onVaultUpdated();
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _enhanceOnly() async {
    if (_busy) return;
    _haptic();
    final activeIdx = widget.studio.activeTargetIndex;
    setState(() {
      _busy = true;
      _statusMsg = _upscale4x
          ? 'Enhancing & 4× upscaling...'
          : 'Running HD face restore...';
    });
    try {
      final res = await EngineBridge.enhanceActiveTarget(
        restoreStrength: _restoreStrength,
        upscale4x: _upscale4x,
      );
      if (!mounted) return;
      if (res['ok'] == true) {
        final path = res['resultPath']?.toString() ?? '';
        if (res['snapshot'] is Map) {
          widget.onStudioChanged(
            StudioSnapshot.fromMap(res['snapshot'] as Map<dynamic, dynamic>),
          );
        }
        if (res['meta'] is Map) {
          _activeMetaByTarget[activeIdx] = Map<String, dynamic>.from(
            res['meta'] as Map,
          );
        }
        _pushHistory(activeIdx, path, _lastTelemetry);
        setState(() {
          _lastTelemetry = res['telemetry'] is Map
              ? SwapTelemetry.fromMap(res['telemetry'] as Map<dynamic, dynamic>)
              : _lastTelemetry;
          _statusMsg = null;
        });
        widget.onVaultUpdated();
      } else {
        setState(
          () => _statusMsg = res['error']?.toString() ?? 'Enhance failed',
        );
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _applyGrade() async {
    if (_busy) return;
    final activeIdx = widget.studio.activeTargetIndex;
    setState(() {
      _busy = true;
      _statusMsg = 'Applying C++ Pro Color Grade...';
    });
    try {
      final res = await EngineBridge.applyStudioProGrade(
        params: _gradeParams,
        targetIndex: activeIdx,
      );
      if (!mounted) return;
      if (res['ok'] == true) {
        final path = res['resultPath']?.toString() ?? '';
        if (res['snapshot'] is Map) {
          widget.onStudioChanged(
            StudioSnapshot.fromMap(res['snapshot'] as Map<dynamic, dynamic>),
          );
        }
        _pushHistory(activeIdx, path, _lastTelemetry);
        final meta = _activeMetaByTarget[activeIdx];
        if (meta != null) {
          final s = meta['settings'] is Map
              ? Map<String, dynamic>.from(meta['settings'] as Map)
              : <String, dynamic>{};
          s['usedProGrade'] = true;
          s['gradePreset'] = _activeGradePreset;
          meta['settings'] = s;
        }
        setState(() => _statusMsg = null);
      } else {
        setState(() => _statusMsg = res['error']?.toString() ?? 'Grade failed');
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _openProGradeSheet() async {
    await showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      builder: (ctx) {
        final cs = Theme.of(ctx).colorScheme;
        return StatefulBuilder(
          builder: (ctx, setSheetState) {
            void pickPreset(String id) {
              setSheetState(() {
                _activeGradePreset = id;
                for (int i = 0; i < 24; i++) {
                  _gradeParams[i] = 0.0;
                }
                switch (id) {
                  case 'cinema':
                    _gradeParams[1] = 0.18; // contrast
                    _gradeParams[3] = 0.14; // warmth
                    _gradeParams[7] = 0.22; // clarity
                    _gradeParams[18] = 0.35; // vignette
                    break;
                  case 'noir':
                    _gradeParams[1] = 0.32;
                    _gradeParams[2] = -0.95; // desaturate
                    _gradeParams[18] = 0.45; // vignette
                    _gradeParams[19] = 0.28; // grain
                    break;
                  case 'golden':
                    _gradeParams[0] = 0.06;
                    _gradeParams[3] = 0.35;
                    _gradeParams[13] = 0.25; // deShine
                    _gradeParams[18] = 0.22; // vignette
                    break;
                  case 'cyber':
                    _gradeParams[1] = 0.22;
                    _gradeParams[2] = 0.28;
                    _gradeParams[3] = -0.28; // cool
                    _gradeParams[4] = 0.18; // magenta tint
                    break;
                  case 'vintage':
                    _gradeParams[1] = -0.10;
                    _gradeParams[2] = -0.22;
                    _gradeParams[18] = 0.30; // vignette
                    _gradeParams[19] = 0.32; // grain
                    break;
                }
              });
            }

            return Padding(
              padding: const EdgeInsets.fromLTRB(16, 16, 16, 22),
              child: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Icon(Icons.color_lens_rounded, color: cs.primary),
                        const SizedBox(width: 8),
                        const Text(
                          'Darkroom Grade & Face Polish',
                          style: TextStyle(
                            fontSize: 16,
                            fontWeight: FontWeight.w800,
                          ),
                        ),
                        const Spacer(),
                        TextButton(
                          onPressed: () => pickPreset('none'),
                          child: const Text('Reset'),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    SingleChildScrollView(
                      scrollDirection: Axis.horizontal,
                      child: Row(
                        children: [
                          for (final p in [
                            ('none', 'Neutral'),
                            ('cinema', 'Cinema'),
                            ('golden', 'Golden Hour'),
                            ('cyber', 'Cyber Cool'),
                            ('vintage', 'Kodak Film'),
                            ('noir', 'Noir B&W'),
                          ])
                            Padding(
                              padding: const EdgeInsets.only(right: 6),
                              child: ChoiceChip(
                                label: Text(p.$2),
                                selected: _activeGradePreset == p.$1,
                                onSelected: (_) => pickPreset(p.$1),
                              ),
                            ),
                        ],
                      ),
                    ),
                    const SizedBox(height: 8),
                    _GradeSliderRow(
                      label: 'Exposure / Brightness',
                      value: _gradeParams[0],
                      min: -0.5,
                      max: 0.5,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[0] = v),
                    ),
                    _GradeSliderRow(
                      label: 'Contrast',
                      value: _gradeParams[1],
                      min: -0.5,
                      max: 0.6,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[1] = v),
                    ),
                    _GradeSliderRow(
                      label: 'Saturation',
                      value: _gradeParams[2],
                      min: -1.0,
                      max: 0.8,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[2] = v),
                    ),
                    _GradeSliderRow(
                      label: 'Color Temp (Warm/Cool)',
                      value: _gradeParams[3],
                      min: -0.6,
                      max: 0.6,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[3] = v),
                    ),
                    _GradeSliderRow(
                      label: 'Clarity / Micro-Contrast',
                      value: _gradeParams[7],
                      min: 0.0,
                      max: 0.8,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[7] = v),
                    ),
                    _GradeSliderRow(
                      label: 'Specular De-Shine',
                      value: _gradeParams[13],
                      min: 0.0,
                      max: 1.0,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[13] = v),
                    ),
                    _GradeSliderRow(
                      label: 'Neck & Chest Tone Bridge',
                      value: _gradeParams[23],
                      min: 0.0,
                      max: 1.0,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[23] = v),
                    ),
                    _GradeSliderRow(
                      label: 'Portrait Bokeh Blur',
                      value: _gradeParams[11],
                      min: 0.0,
                      max: 1.0,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[11] = v),
                    ),
                    _GradeSliderRow(
                      label: 'Vignette',
                      value: _gradeParams[18],
                      min: 0.0,
                      max: 0.9,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[18] = v),
                    ),
                    _GradeSliderRow(
                      label: 'Film Grain',
                      value: _gradeParams[19],
                      min: 0.0,
                      max: 0.6,
                      onChanged: (v) =>
                          setSheetState(() => _gradeParams[19] = v),
                    ),
                    const SizedBox(height: 10),
                    SizedBox(
                      width: double.infinity,
                      child: FilledButton.icon(
                        onPressed: () {
                          Navigator.pop(ctx);
                          _applyGrade();
                        },
                        icon: const Icon(Icons.check_rounded),
                        label: const Text('Apply Color Grade'),
                      ),
                    ),
                  ],
                ),
              ),
            );
          },
        );
      },
    );
  }

  Future<void> _openPersonaSheet() async {
    final personas = await EngineBridge.listPersonas();
    if (!mounted) return;
    final ctrl = TextEditingController();
    await showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      builder: (ctx) {
        final cs = Theme.of(ctx).colorScheme;
        return Padding(
          padding: EdgeInsets.fromLTRB(
            16,
            16,
            16,
            MediaQuery.of(ctx).viewInsets.bottom + 20,
          ),
          child: StatefulBuilder(
            builder: (ctx, setSheetState) {
              return Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(Icons.badge_rounded, color: cs.primary),
                      const SizedBox(width: 8),
                      const Text(
                        'Saved Face Personas',
                        style: TextStyle(
                          fontSize: 16,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                      const Spacer(),
                      if (widget.studio.activePersonaId != null)
                        TextButton(
                          onPressed: () async {
                            final snap = await EngineBridge.applyPersona(null);
                            widget.onStudioChanged(snap);
                            if (ctx.mounted) Navigator.pop(ctx);
                          },
                          child: const Text('Clear Active'),
                        ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  if (widget.studio.sources.isNotEmpty)
                    Row(
                      children: [
                        Expanded(
                          child: TextField(
                            controller: ctrl,
                            decoration: const InputDecoration(
                              hintText: 'Save current source(s) as...',
                              isDense: true,
                              border: OutlineInputBorder(),
                            ),
                          ),
                        ),
                        const SizedBox(width: 8),
                        FilledButton(
                          onPressed: () async {
                            // Both handles are taken before the await. `ctx.mounted`
                            // proves the dialog context survived, but the State's own
                            // context is a different object and needs its own check.
                            final messenger = ScaffoldMessenger.of(context);
                            final navigator = Navigator.of(ctx);
                            final res = await EngineBridge.savePersona(
                              ctrl.text.trim(),
                            );
                            if (!ctx.mounted) return;
                            if (res['ok'] == true) {
                              navigator.pop();
                              messenger.showSnackBar(
                                const SnackBar(
                                  content: Text(
                                    'Saved Persona to Identity Vault',
                                  ),
                                ),
                              );
                            } else {
                              messenger.showSnackBar(
                                SnackBar(
                                  content: Text(
                                    res['error']?.toString() ??
                                        'Could not save',
                                  ),
                                ),
                              );
                            }
                          },
                          child: const Text('Save'),
                        ),
                      ],
                    ),
                  const SizedBox(height: 12),
                  if (personas.isEmpty)
                    Padding(
                      padding: const EdgeInsets.symmetric(vertical: 16),
                      child: Center(
                        child: Text(
                          'No saved personas yet. Load Source(s) and tap Save above.',
                          style: TextStyle(
                            fontSize: 12.2,
                            color: cs.onSurfaceVariant,
                          ),
                        ),
                      ),
                    )
                  else
                    ConstrainedBox(
                      constraints: const BoxConstraints(maxHeight: 260),
                      child: ListView.builder(
                        shrinkWrap: true,
                        itemCount: personas.length,
                        itemBuilder: (_, i) {
                          final p = personas[i];
                          final active = widget.studio.activePersonaId == p.id;
                          return ListTile(
                            leading: CircleAvatar(
                              backgroundImage:
                                  p.avatarPath.isNotEmpty &&
                                      File(p.avatarPath).existsSync()
                                  ? FileImage(File(p.avatarPath))
                                  : null,
                              child: p.avatarPath.isEmpty
                                  ? const Icon(Icons.face_rounded)
                                  : null,
                            ),
                            title: Text(
                              p.name,
                              style: const TextStyle(
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                            subtitle: Text('${p.sourceCount} fused source(s)'),
                            trailing: Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                FilledButton.tonal(
                                  onPressed: () async {
                                    final snap =
                                        await EngineBridge.applyPersona(p.id);
                                    widget.onStudioChanged(snap);
                                    if (ctx.mounted) Navigator.pop(ctx);
                                  },
                                  child: Text(active ? 'Active' : 'Use'),
                                ),
                                IconButton(
                                  icon: Icon(
                                    Icons.delete_outline_rounded,
                                    color: cs.error,
                                    size: 19,
                                  ),
                                  onPressed: () async {
                                    await EngineBridge.deletePersona(p.id);
                                    final updated =
                                        await EngineBridge.listPersonas();
                                    setSheetState(() {
                                      personas
                                        ..clear()
                                        ..addAll(updated);
                                    });
                                  },
                                ),
                              ],
                            ),
                          );
                        },
                      ),
                    ),
                ],
              );
            },
          ),
        );
      },
    );
  }

  Future<void> _exportArtifact(String kind, String label) async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _statusMsg = 'Exporting $label...';
    });
    try {
      final res = await EngineBridge.exportStudioArtifact(
        kind: kind,
        targetIndex: widget.studio.activeTargetIndex,
      );
      if (!mounted) return;
      setState(
        () => _statusMsg = res['ok'] == true
            ? '$label ready to share'
            : (res['error']?.toString() ?? 'Export failed'),
      );
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  /// Opens one image fullscreen for inspection, with no result required.
  ///
  /// Before a swap there was no way to look closely at the source or the target: the canvas
  /// allows pinch-zoom but it is boxed between the toolbars, and the existing lightbox only
  /// opened on a finished result. Judging whether the *input* is usable is the same job, so
  /// it gets the same viewer.
  Future<void> _openInspect(String path, String title, String? subtitle) async {
    await Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => ZoomLightboxPage(
          resultPath: path,
          origPath: null,
          title: title,
          subtitle: subtitle,
        ),
      ),
    );
  }

  Future<void> _openZoomLightbox(
    TargetItemInfo target,
    String resultPath,
  ) async {
    await Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => ZoomLightboxPage(
          resultPath: resultPath,
          origPath: target.path,
          title: 'Target ${target.index + 1} Result',
          subtitle: '${target.width}×${target.height}',
          onExportGallery: _quickSaveCurrent,
          onShare: () => EngineBridge.shareStudioResult(
            targetIndex: target.index,
            mode: 'card',
          ),
        ),
      ),
    );
  }

  Future<void> _quickSaveCurrent() async {
    if (_busy) return;
    final idx = widget.studio.activeTargetIndex;
    final overridePath = _activeResultByTarget[idx];
    setState(() {
      _busy = true;
      _statusMsg = 'Exporting full resolution to Gallery...';
    });
    try {
      final res = await EngineBridge.saveFullRes(
        targetIndex: idx,
        overridePath: overridePath,
      );
      if (!mounted) return;
      if (res['ok'] == true) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(
              'Saved ${res['width']}×${res['height']} to Pictures/TurboSwap',
            ),
          ),
        );
        setState(() => _statusMsg = null);
      } else {
        setState(() => _statusMsg = res['error']?.toString() ?? 'Save failed');
      }
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _saveAllBatch() async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _statusMsg =
          'Saving all ${widget.studio.targets.length} targets to Gallery...';
    });
    try {
      final res = await EngineBridge.saveAllToGallery(_batchMode);
      if (!mounted) return;
      final count = (res['savedCount'] as num?)?.toInt() ?? 0;
      final tot = (res['total'] as num?)?.toInt() ?? 0;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text('Exported $count/$tot images to Pictures/TurboSwap'),
        ),
      );
      setState(() => _statusMsg = null);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _clearAll() async {
    if (_busy) return;
    final snap = await EngineBridge.clearAll();
    widget.onStudioChanged(snap);
    setState(() {
      _history.clear();
      _historyCursor = -1;
      _activeResultByTarget.clear();
      _lastTelemetry = null;
      _rescuePts.clear();
      _rescueMode = false;
      _brushMode = false;
      _brushCursorLocal = null;
      _splitCompare = widget.settings.studioSplitCompare;
      _statusMsg = null;
      _zoomCtrl.value = Matrix4.identity();
    });
    _syncSwipeLock();
  }

  Offset _mapViewportToImageNorm(Offset localPos, Size boxSize) {
    final inv = Matrix4.tryInvert(_zoomCtrl.value);
    final scenePos = inv != null
        ? MatrixUtils.transformPoint(inv, localPos)
        : localPos;
    final target = widget.studio.activeTarget;
    final imgW = target?.width.toDouble() ?? 0.0;
    final imgH = target?.height.toDouble() ?? 0.0;
    if (imgW > 0 && imgH > 0) {
      final scale = (boxSize.width / imgW < boxSize.height / imgH)
          ? boxSize.width / imgW
          : boxSize.height / imgH;
      final drawW = imgW * scale;
      final drawH = imgH * scale;
      final offX = (boxSize.width - drawW) * 0.5;
      final offY = (boxSize.height - drawH) * 0.5;
      return Offset(
        ((scenePos.dx - offX) / drawW).clamp(0.0, 1.0),
        ((scenePos.dy - offY) / drawH).clamp(0.0, 1.0),
      );
    }
    return Offset(
      (scenePos.dx / boxSize.width).clamp(0.0, 1.0),
      (scenePos.dy / boxSize.height).clamp(0.0, 1.0),
    );
  }

  Future<void> _handleBrushAt(
    Offset localPos,
    Size boxSize, {
    bool force = false,
  }) async {
    if (!_brushMode || _busy || boxSize.width <= 0 || boxSize.height <= 0) {
      return;
    }
    if (!force) {
      if (_brushBusy) return;
      final now = DateTime.now().millisecondsSinceEpoch;
      final dist = _lastBrushStrokeLocal == null
          ? 999.0
          : (localPos - _lastBrushStrokeLocal!).distance;
      if (now - _lastBrushTickMs < 48 && dist < 8.0) return;
      _lastBrushTickMs = now;
    }
    _lastBrushStrokeLocal = localPos;
    _brushBusy = true;
    try {
      final norm = _mapViewportToImageNorm(localPos, boxSize);
      final activeIdx = widget.studio.activeTargetIndex;
      final res = await EngineBridge.applyStudioBrushStroke(
        cxNorm: norm.dx,
        cyNorm: norm.dy,
        radiusPx: _brushRadius,
        mode: _brushType,
        strength: 0.85,
        targetIndex: activeIdx,
      );
      if (!mounted) return;
      if (res['ok'] == true) {
        final path = res['resultPath']?.toString() ?? '';
        if (res['snapshot'] is Map) {
          widget.onStudioChanged(
            StudioSnapshot.fromMap(res['snapshot'] as Map),
          );
        }
        if (path.isNotEmpty) {
          setState(() => _activeResultByTarget[activeIdx] = path);
        }
      }
    } finally {
      _brushBusy = false;
    }
  }

  Future<void> _clearActiveTargetWithUndo(int idx) async {
    if (_busy) return;
    final snap = await EngineBridge.clearTarget(idx);
    _activeResultByTarget.remove(idx);
    widget.onStudioChanged(snap);
    if (!mounted) return;
    ScaffoldMessenger.of(context)
      ..hideCurrentSnackBar()
      ..showSnackBar(
        SnackBar(
          duration: const Duration(seconds: 5),
          content: const Text('Target cleared'),
          action: SnackBarAction(
            label: 'UNDO',
            onPressed: () async {
              final restored = await EngineBridge.undoClearTarget();
              if (!mounted) return;
              widget.onStudioChanged(restored);
            },
          ),
        ),
      );
  }

  Future<void> _run3UpComparison() async {
    if (_busy || !widget.studio.srcReady || !widget.studio.targetReady) return;
    setState(() {
      _busy = true;
      _statusMsg = 'Rendering 3-Up Swapper Comparison...';
    });
    try {
      final res = await EngineBridge.generate3UpSwapperGrid(
        skinMatch: _skinMatch,
        relight: _relight,
        feather: _feather,
        antiMosaic: _antiMosaic,
        restoreStrength: _restoreStrength,
        identityBlend: _identityBlend,
        hdRestore: _hdRestore,
        keepOcclusion: _keepOcclusion,
        maskExpand: _maskExpand,
        gazePreserve: _gazePreserve,
      );
      if (!mounted) return;
      if (res['ok'] != true) {
        setState(
          () => _statusMsg = res['error']?.toString() ?? '3-Up Grid failed',
        );
        return;
      }
      setState(() => _statusMsg = null);
      final gridPath = res['gridPath']?.toString() ?? '';
      final items = (res['items'] as List?)?.cast<Map>() ?? const [];
      await showModalBottomSheet(
        context: context,
        isScrollControlled: true,
        builder: (ctx) {
          final cs = Theme.of(ctx).colorScheme;
          return SafeArea(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(16, 16, 16, 20),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(Icons.grid_view_rounded, color: cs.primary),
                      const SizedBox(width: 8),
                      const Text(
                        '3-Up Swapper Comparison',
                        style: TextStyle(
                          fontSize: 16,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                      const Spacer(),
                      IconButton(
                        onPressed: () => Navigator.pop(ctx),
                        icon: const Icon(Icons.close_rounded),
                      ),
                    ],
                  ),
                  if (gridPath.isNotEmpty && File(gridPath).existsSync()) ...[
                    const SizedBox(height: 8),
                    ClipRRect(
                      borderRadius: BorderRadius.circular(14),
                      child: Image.file(File(gridPath), fit: BoxFit.contain),
                    ),
                  ],
                  const SizedBox(height: 12),
                  for (final it in items)
                    ListTile(
                      dense: true,
                      leading: Icon(Icons.memory_rounded, color: cs.primary),
                      title: Text(
                        '${it['label'] ?? it['id']}',
                        style: const TextStyle(fontWeight: FontWeight.w700),
                      ),
                      subtitle: Text('Latency: ${it['ms'] ?? 0} ms'),
                      trailing: it['path'] != null
                          ? TextButton(
                              onPressed: () {
                                final p = it['path'].toString();
                                final idx = widget.studio.activeTargetIndex;
                                setState(() => _activeResultByTarget[idx] = p);
                                _pushHistory(idx, p, _lastTelemetry);
                                Navigator.pop(ctx);
                              },
                              child: const Text('Use'),
                            )
                          : const Text('N/A'),
                    ),
                ],
              ),
            ),
          );
        },
      );
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  List<Map<String, dynamic>> _parseRecipes() {
    try {
      final raw = jsonDecode(widget.settings.studioRecipesJson);
      if (raw is List) {
        return raw
            .whereType<Map>()
            .map((e) => Map<String, dynamic>.from(e))
            .toList();
      }
    } catch (_) {}
    return [];
  }

  Future<void> _saveRecipes(List<Map<String, dynamic>> list) async {
    await widget.onUpdateSettings?.call({
      'studioRecipesJson': jsonEncode(list),
    });
  }

  Future<void> _openRecipesSheet() async {
    final nameCtrl = TextEditingController();
    await showModalBottomSheet(
      context: context,
      isScrollControlled: true,
      builder: (ctx) {
        final cs = Theme.of(ctx).colorScheme;
        return StatefulBuilder(
          builder: (ctx, setSheetState) {
            final recipes = _parseRecipes();
            return Padding(
              padding: EdgeInsets.fromLTRB(
                16,
                16,
                16,
                MediaQuery.of(ctx).viewInsets.bottom + 20,
              ),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(Icons.auto_stories_rounded, color: cs.primary),
                      const SizedBox(width: 8),
                      const Text(
                        'Saved Studio Recipes',
                        style: TextStyle(
                          fontSize: 16,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Row(
                    children: [
                      Expanded(
                        child: TextField(
                          controller: nameCtrl,
                          decoration: const InputDecoration(
                            isDense: true,
                            hintText: 'Recipe name (e.g. Cinema Soft Skin)',
                            border: OutlineInputBorder(),
                          ),
                        ),
                      ),
                      const SizedBox(width: 8),
                      FilledButton(
                        onPressed: () async {
                          final name = nameCtrl.text.trim();
                          if (name.isEmpty) return;
                          final updated = [
                            ...recipes,
                            {
                              'name': name,
                              'skinMatch': _skinMatch,
                              'relight': _relight,
                              'feather': _feather,
                              'antiMosaic': _antiMosaic,
                              'restoreStrength': _restoreStrength,
                              'identityBlend': _identityBlend,
                              'maskExpand': _maskExpand,
                              'gazePreserve': _gazePreserve,
                              'hdRestore': _hdRestore,
                              'keepOcclusion': _keepOcclusion,
                              'gradePreset': _activeGradePreset,
                              'gradeParams': List<double>.from(_gradeParams),
                            },
                          ];
                          await _saveRecipes(updated);
                          nameCtrl.clear();
                          setSheetState(() {});
                        },
                        child: const Text('Save'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  if (recipes.isEmpty)
                    Padding(
                      padding: const EdgeInsets.symmetric(vertical: 12),
                      child: Text(
                        'No saved recipes yet. Dial in your sliders & Darkroom Grade, then tap Save.',
                        style: TextStyle(
                          fontSize: 12.2,
                          color: cs.onSurfaceVariant,
                        ),
                      ),
                    )
                  else
                    ConstrainedBox(
                      constraints: const BoxConstraints(maxHeight: 280),
                      child: ListView.builder(
                        shrinkWrap: true,
                        itemCount: recipes.length,
                        itemBuilder: (_, i) {
                          final r = recipes[i];
                          return ListTile(
                            dense: true,
                            leading: Icon(
                              Icons.tune_rounded,
                              color: cs.primary,
                            ),
                            title: Text(
                              r['name']?.toString() ?? 'Recipe ${i + 1}',
                              style: const TextStyle(
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                            subtitle: Text(
                              'Skin ${((r['skinMatch'] as num? ?? 0.94) * 100).round()}% · Restore ${((r['restoreStrength'] as num? ?? 0.72) * 100).round()}% · ${r['gradePreset'] ?? 'none'}',
                              style: const TextStyle(fontSize: 11.2),
                            ),
                            trailing: IconButton(
                              icon: const Icon(
                                Icons.delete_outline_rounded,
                                size: 18,
                              ),
                              onPressed: () async {
                                final updated = [...recipes]..removeAt(i);
                                await _saveRecipes(updated);
                                setSheetState(() {});
                              },
                            ),
                            onTap: () {
                              setState(() {
                                _skinMatch =
                                    (r['skinMatch'] as num?)?.toDouble() ??
                                    _skinMatch;
                                _relight =
                                    (r['relight'] as num?)?.toDouble() ??
                                    _relight;
                                _feather =
                                    (r['feather'] as num?)?.toDouble() ??
                                    _feather;
                                _antiMosaic =
                                    (r['antiMosaic'] as num?)?.toDouble() ??
                                    _antiMosaic;
                                _restoreStrength =
                                    (r['restoreStrength'] as num?)
                                        ?.toDouble() ??
                                    _restoreStrength;
                                _identityBlend =
                                    (r['identityBlend'] as num?)?.toDouble() ??
                                    _identityBlend;
                                _maskExpand =
                                    (r['maskExpand'] as num?)?.toDouble() ??
                                    _maskExpand;
                                _gazePreserve =
                                    (r['gazePreserve'] as num?)?.toDouble() ??
                                    _gazePreserve;
                                _hdRestore = r['hdRestore'] != false;
                                _keepOcclusion = r['keepOcclusion'] != false;
                                _activeGradePreset =
                                    r['gradePreset']?.toString() ?? 'none';
                                final gp = r['gradeParams'];
                                if (gp is List && gp.length == 24) {
                                  for (int j = 0; j < 24; j++) {
                                    _gradeParams[j] =
                                        (gp[j] as num?)?.toDouble() ?? 0.0;
                                  }
                                }
                              });
                              Navigator.pop(ctx);
                              ScaffoldMessenger.of(context).showSnackBar(
                                SnackBar(
                                  content: Text('Loaded recipe "${r['name']}"'),
                                ),
                              );
                            },
                          );
                        },
                      ),
                    ),
                ],
              ),
            );
          },
        );
      },
    );
    nameCtrl.dispose();
  }

  Widget _buildVisualHistoryStrip(
    ColorScheme cs,
    int targetIndex,
    String? activePath,
  ) {
    final entries = <int>[];
    for (int i = 0; i < _history.length; i++) {
      if (_history[i].targetIndex == targetIndex &&
          File(_history[i].resultPath).existsSync()) {
        entries.add(i);
      }
    }
    if (entries.isEmpty) return const SizedBox.shrink();
    return SizedBox(
      height: 60,
      child: ListView.separated(
        scrollDirection: Axis.horizontal,
        physics: const BouncingScrollPhysics(),
        itemCount: entries.length,
        separatorBuilder: (_, __) => const SizedBox(width: 8),
        itemBuilder: (ctx, listIdx) {
          final hIdx = entries[listIdx];
          final entry = _history[hIdx];
          final selected =
              hIdx == _historyCursor || entry.resultPath == activePath;
          return GestureDetector(
            onTap: () {
              setState(() {
                _historyCursor = hIdx;
                _activeResultByTarget[targetIndex] = entry.resultPath;
                _lastTelemetry = entry.telemetry;
              });
            },
            child: Container(
              width: 56,
              height: 60,
              decoration: BoxDecoration(
                borderRadius: BorderRadius.circular(10),
                border: Border.all(
                  color: selected ? cs.primary : cs.outlineVariant,
                  width: selected ? 2.4 : 1.0,
                ),
              ),
              child: ClipRRect(
                borderRadius: BorderRadius.circular(8),
                child: Stack(
                  fit: StackFit.expand,
                  children: [
                    Image.file(File(entry.resultPath), fit: BoxFit.cover),
                    Positioned(
                      right: 2,
                      bottom: 2,
                      child: Container(
                        padding: const EdgeInsets.symmetric(
                          horizontal: 4,
                          vertical: 1,
                        ),
                        decoration: BoxDecoration(
                          color: Colors.black.withValues(alpha: 0.7),
                          borderRadius: BorderRadius.circular(4),
                        ),
                        child: Text(
                          '#${listIdx + 1}',
                          style: const TextStyle(
                            fontSize: 9,
                            color: Colors.white,
                            fontWeight: FontWeight.w800,
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          );
        },
      ),
    );
  }

  Future<void> _handleRescueTap(Offset localPos, Size boxSize) async {
    if (!_rescueMode || boxSize.width <= 0 || boxSize.height <= 0) return;
    final norm = _mapViewportToImageNorm(localPos, boxSize);
    setState(() => _rescuePts.add(norm));
    if (_rescuePts.length == 3) {
      final pts6 = <double>[
        _rescuePts[0].dx,
        _rescuePts[0].dy,
        _rescuePts[1].dx,
        _rescuePts[1].dy,
        _rescuePts[2].dx,
        _rescuePts[2].dy,
      ];
      setState(() {
        _busy = true;
        _statusMsg = 'Solving 3-point pose...';
      });
      final snap = await EngineBridge.applyManualRescue(pts6, 0.35);
      widget.onStudioChanged(snap);
      if (!mounted) return;
      setState(() {
        _busy = false;
        _rescueMode = false;
        _rescuePts.clear();
        _statusMsg = snap.targetReady
            ? '3-point alignment locked'
            : 'Could not fit 3 points';
      });
      _syncSwipeLock();
    }
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final studio = widget.studio;
    final activeTarget = studio.activeTarget;
    final activeResultPath = activeTarget != null
        ? (_activeResultByTarget[activeTarget.index] ?? activeTarget.resultPath)
        : null;
    final hasResult =
        activeResultPath != null && File(activeResultPath).existsSync();
    final hasBatch = studio.targets.length > 1;
    final hasAnyMedia =
        studio.sources.isNotEmpty ||
        studio.sides.isNotEmpty ||
        studio.targets.isNotEmpty;

    return Scaffold(
      appBar: AppBar(
        titleSpacing: 16,
        title: Row(
          children: [
            ClipRRect(
              borderRadius: BorderRadius.circular(10),
              child: Image.asset(
                'assets/brand/icon_192.png',
                width: 28,
                height: 28,
              ),
            ),
            const SizedBox(width: 10),
            const Expanded(
              child: Text(
                'TurboSwap',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
              ),
            ),
          ],
        ),
        actions: [
          IconButton(
            tooltip: 'Paste Target from Clipboard',
            onPressed: !_busy ? () => _pasteClipboard('target') : null,
            icon: const Icon(Icons.content_paste_rounded, size: 20),
          ),
          IconButton(
            tooltip: 'Undo',
            onPressed: _canUndo && !_busy ? _undo : null,
            icon: const Icon(Icons.undo_rounded, size: 21),
          ),
          IconButton(
            tooltip: 'Redo',
            onPressed: _canRedo && !_busy ? _redo : null,
            icon: const Icon(Icons.redo_rounded, size: 21),
          ),
          IconButton(
            tooltip: 'Clear All',
            onPressed: hasAnyMedia && !_busy ? _clearAll : null,
            icon: const Icon(Icons.delete_sweep_rounded, size: 21),
          ),
          const SizedBox(width: 4),
        ],
      ),
      // Studio was the last tab still built as one long ListView. Every card was reachable and
      // none was findable, and the picture scrolled away the moment you went looking for a
      // slider. It now uses the same SectionedWorkspace as Video and V2: pinned preview, named
      // short pages, primary action in the footer. Nothing about what the controls DO changed -
      // every card, slider and button below is the original widget in a new place.
      body: Column(
        children: [
          if (!widget.coreModelsReady)
            Padding(
              padding: const EdgeInsets.fromLTRB(14, 4, 14, 0),
              child: _coreModelsBanner(cs),
            ),
          Expanded(
            child: SectionedWorkspace(
              preview: Padding(
                padding: const EdgeInsets.fromLTRB(14, 4, 14, 8),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    _buildViewportCard(
                      cs,
                      activeTarget,
                      activeResultPath,
                      hasResult,
                      pinnedBar: true,
                    ),
                    // The one-line progress/status message stays pinned with the picture. It
                    // used to live at the bottom of the scroll, so "Batch complete" arrived
                    // after the user had already scrolled away from it.
                    if (_statusMsg != null && _statusMsg!.isNotEmpty)
                      Container(
                        margin: const EdgeInsets.only(top: 8),
                        padding: const EdgeInsets.symmetric(
                          horizontal: 12,
                          vertical: 8,
                        ),
                        decoration: BoxDecoration(
                          color: cs.surfaceContainerHigh,
                          borderRadius: BorderRadius.circular(12),
                        ),
                        child: Text(
                          _statusMsg!,
                          style: TextStyle(
                            fontSize: 12.2,
                            color: cs.onSurfaceVariant,
                          ),
                        ),
                      ),
                  ],
                ),
              ),
              sectionTitles: const [
                'Targets',
                'Sources',
                'Tune',
                'Actions',
                'Status',
              ],
              footer: _buildStudioFooter(cs, studio, hasResult, hasBatch),
              sections: [
                // ---- Targets ------------------------------------------------------------
                ListView(
                  physics: const BouncingScrollPhysics(),
                  padding: const EdgeInsets.fromLTRB(14, 0, 14, 20),
                  children: [
                    _buildTargetQueueStrip(cs, studio),
                    if (activeTarget != null &&
                        _history.any((h) => h.targetIndex == activeTarget.index)) ...[
                      const SizedBox(height: 8),
                      _buildVisualHistoryStrip(cs, activeTarget.index, activeResultPath),
                    ],
                  ],
                ),
                // ---- Sources -----------------------------------------------------------
                ListView(
                  physics: const BouncingScrollPhysics(),
                  padding: const EdgeInsets.fromLTRB(14, 0, 14, 20),
                  children: [
                    _buildSourceDecks(cs, studio),
                    if (studio.sources.length > 1) ...[
                      const SizedBox(height: 8),
                      _buildSourceWeightsCard(cs, studio),
                    ],
                  ],
                ),
                // ---- Tune --------------------------------------------------------------
                ListView(
                  physics: const BouncingScrollPhysics(),
                  padding: const EdgeInsets.fromLTRB(14, 0, 14, 20),
                  children: [
                    if (hasResult) ...[
                      Wrap(
                        spacing: 10,
                        crossAxisAlignment: WrapCrossAlignment.center,
                        children: [
                          FilterChip(
                            key: const ValueKey('studio-brush-toggle'),
                            label: const Text('Touch-up brush'),
                            avatar: const Icon(Icons.brush_rounded, size: 15),
                            selected: _brushMode,
                            onSelected: (v) {
                              setState(() {
                                _brushMode = v;
                                if (v) _rescueMode = false;
                                if (!v) _brushCursorLocal = null;
                              });
                              _syncSwipeLock();
                            },
                          ),
                          if (_brushMode)
                            const Text('Paint on the image; scroll outside it.'),
                        ],
                      ),
                      if (_brushMode) ...[
                        const SizedBox(height: 8),
                        _buildBrushCard(cs),
                      ],
                    ],
                    _buildControlsCard(cs),
                  ],
                ),
                // ---- Actions -----------------------------------------------------------
                ListView(
                  physics: const BouncingScrollPhysics(),
                  padding: const EdgeInsets.fromLTRB(14, 0, 14, 20),
                  children: [
                    _buildStudioActions(
                      cs,
                      studio,
                      activeTarget,
                      activeResultPath,
                      hasResult,
                      hasBatch,
                    ),
                  ],
                ),
                // ---- Status ------------------------------------------------------------
                ListView(
                  physics: const BouncingScrollPhysics(),
                  padding: const EdgeInsets.fromLTRB(14, 0, 14, 20),
                  children: [
                    if (_lastTelemetry != null)
                      _buildTelemetryCard(cs, _lastTelemetry!),
                  ],
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }

  /// The core-models warning, unchanged in content, lifted out of the scroll so the pinned
  /// layout has somewhere to put it.
  Widget _coreModelsBanner(ColorScheme cs) => Card(
    color: cs.errorContainer.withValues(alpha: 0.45),
    child: Padding(
      padding: const EdgeInsets.all(12),
      child: Row(
        children: [
          Icon(Icons.cloud_download_rounded, color: cs.error),
          const SizedBox(width: 10),
          const Expanded(
            child: Text(
              'Core neural models missing. Download in Models Hub for neural swaps.',
              style: TextStyle(fontSize: 12.2, fontWeight: FontWeight.w600),
            ),
          ),
          TextButton(
            onPressed: widget.onOpenModelsHub,
            child: const Text('Models'),
          ),
        ],
      ),
    ),
  );


  /// The brush mode card: type chips and size slider.
  Widget _buildBrushCard(ColorScheme cs) =>
        Card(
          child: Padding(
            padding: const EdgeInsets.symmetric(
              horizontal: 12,
              vertical: 8,
            ),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Wrap(
                  spacing: 8,
                  children: [
                    ChoiceChip(
                      label: const Text('Restore original'),
                      selected: _brushType == 0,
                      onSelected: (_) => setState(() => _brushType = 0),
                    ),
                    ChoiceChip(
                      label: const Text('Soften'),
                      selected: _brushType == 1,
                      onSelected: (_) => setState(() => _brushType = 1),
                    ),
                  ],
                ),
                Row(
                  children: [
                    const Text('Brush size'),
                    Expanded(
                      child: Slider(
                        value: _brushRadius,
                        min: 16,
                        max: 72,
                        onChanged: (v) =>
                            setState(() => _brushRadius = v),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        );

  /// Per-source blend weights, shown only when more than one source photo is loaded.
  Widget _buildSourceWeightsCard(ColorScheme cs, StudioSnapshot studio) =>
      Card(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(12, 10, 12, 6),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                'Multi-Source Blend Weights',
                style: TextStyle(
                  fontSize: 12.2,
                  fontWeight: FontWeight.w800,
                  color: cs.primary,
                ),
              ),
              for (int i = 0; i < studio.sources.length; i++)
                Row(
                  children: [
                    Text(
                      'Src ${i + 1}',
                      style: const TextStyle(
                        fontSize: 11.5,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                    Expanded(
                      child: Slider(
                        value:
                            (_sourceWeights.length > i
                                    ? _sourceWeights[i]
                                    : 1.0)
                                .clamp(0.0, 1.0),
                        onChanged: (v) {
                          setState(() {
                            if (_sourceWeights.length !=
                                studio.sources.length) {
                              _sourceWeights = List<double>.filled(
                                studio.sources.length,
                                1.0,
                              );
                            }
                            _sourceWeights[i] = v;
                          });
                        },
                      ),
                    ),
                    Text(
                      '${((_sourceWeights.length > i ? _sourceWeights[i] : 1.0) * 100).round()}%',
                      style: const TextStyle(fontSize: 11.5),
                    ),
                  ],
                ),
            ],
          ),
        ),
      );

  /// Every button that existed in the old primary-action row and the horizontal tools strip,
  /// now a page of its own with the primary action pinned in the footer:
  ///   primary row  - Swap / Batch / Quick Save / Swap Current Only / Save All Batch
  ///   tools strip  - Enhance Only, Cross-Swap, Personas, 3-Up, Recipes, Inspect, Chain, Grade,
  ///                  Details, Pro Export
  /// The order and the conditions are unchanged; only the arrangement moved.
  /// The pinned footer: only the single primary action, so it is never a page change away.
  ///
  /// The old layout put Generate/Quick Save in the middle of a long scroll, below the target
  /// queue and above forty rows of sliders. Keeping the partial-file and the discard decisions
  /// distinct is why Quick Save stays next to Generate instead of vanishing into a menu.
  Widget _buildStudioFooter(
    ColorScheme cs,
    StudioSnapshot studio,
    bool hasResult,
    bool hasBatch,
  ) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(14, 6, 14, 10),
      child: Row(
        children: [
          Expanded(
            flex: 3,
            child: FilledButton.icon(
              // Same conditions as the old inline row: never enabled while busy, and never
              // enabled without both a source and a target.
              onPressed: (!_busy && studio.srcReady && studio.targetReady)
                  ? (hasBatch ? _generateBatch : _generateSingle)
                  : null,
              icon: _busy
                  ? const SizedBox(
                      width: 17,
                      height: 17,
                      child: CircularProgressIndicator(strokeWidth: 2.2),
                    )
                  : Icon(
                      hasBatch
                          ? Icons.auto_awesome_motion_rounded
                          : Icons.auto_awesome_rounded,
                      size: 19,
                    ),
              label: Text(
                _busy
                    ? 'Working...'
                    : (hasBatch
                          ? 'Batch Swap (${studio.targets.length})'
                          : 'Generate Swap'),
              ),
              style: FilledButton.styleFrom(
                minimumSize: const Size.fromHeight(48),
              ),
            ),
          ),
          if (hasResult) ...[
            const SizedBox(width: 8),
            Expanded(
              flex: 2,
              child: FilledButton.tonalIcon(
                onPressed: _busy ? null : _quickSaveCurrent,
                icon: const Icon(Icons.save_alt_rounded, size: 18),
                label: const Text('Quick Save'),
                style: FilledButton.styleFrom(
                  minimumSize: const Size.fromHeight(48),
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildStudioActions(
    ColorScheme cs,
    StudioSnapshot studio,
    TargetItemInfo? activeTarget,
    String? activeResultPath,
    bool hasResult,
    bool hasBatch,
  ) =>
    Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
    Row(
      children: [
        Expanded(
          flex: 3,
          child: FilledButton.icon(
            onPressed: (!_busy && studio.srcReady && studio.targetReady)
                ? (hasBatch ? _generateBatch : _generateSingle)
                : null,
            icon: _busy
                ? const SizedBox(
                    width: 17,
                    height: 17,
                    child: CircularProgressIndicator(strokeWidth: 2.2),
                  )
                : Icon(
                    hasBatch
                        ? Icons.auto_awesome_motion_rounded
                        : Icons.auto_awesome_rounded,
                    size: 19,
                  ),
            label: Text(
              _busy
                  ? 'Working...'
                  : (hasBatch
                        ? 'Batch Swap (${studio.targets.length})'
                        : 'Generate Swap'),
            ),
            style: FilledButton.styleFrom(
              minimumSize: const Size.fromHeight(48),
            ),
          ),
        ),
        if (hasResult) ...[
          const SizedBox(width: 8),
          Expanded(
            flex: 2,
            child: FilledButton.tonalIcon(
              onPressed: _busy ? null : _quickSaveCurrent,
              icon: const Icon(Icons.save_alt_rounded, size: 18),
              label: const Text('Quick Save'),
              style: FilledButton.styleFrom(
                minimumSize: const Size.fromHeight(48),
              ),
            ),
          ),
        ],
      ],
    ),
    if (hasBatch) ...[
      const SizedBox(height: 8),
      Row(
        children: [
          Expanded(
            child: OutlinedButton.icon(
              onPressed: (!_busy && studio.srcReady && studio.targetReady)
                  ? _generateSingle
                  : null,
              icon: const Icon(Icons.crop_original_rounded, size: 17),
              label: const Text('Swap Current Only'),
            ),
          ),
          const SizedBox(width: 8),
          Expanded(
            child: OutlinedButton.icon(
              onPressed:
                  (!_busy &&
                      studio.targets.any((t) => t.resultPath != null))
                  ? _saveAllBatch
                  : null,
              icon: const Icon(Icons.download_done_rounded, size: 17),
              label: const Text('Save All Batch'),
            ),
          ),
        ],
      ),
    ],
    if (activeTarget != null) ...[
      const SizedBox(height: 8),
      SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        physics: const BouncingScrollPhysics(),
        child: Row(
          children: [
            OutlinedButton.icon(
              onPressed: !_busy ? _enhanceOnly : null,
              icon: const Icon(Icons.auto_fix_normal_rounded, size: 16),
              label: const Text('Enhance Only'),
            ),
            if (activeTarget.faces.length >= 2) ...[
              const SizedBox(width: 8),
              OutlinedButton.icon(
                onPressed: !_busy ? _autoCrossSwap : null,
                icon: const Icon(Icons.swap_horiz_rounded, size: 16),
                label: const Text('Cross-Swap Group'),
              ),
            ],
            const SizedBox(width: 8),
            OutlinedButton.icon(
              onPressed: !_busy ? _openPersonaSheet : null,
              icon: const Icon(Icons.badge_rounded, size: 16),
              label: Text(
                studio.activePersonaName != null
                    ? 'Persona: ${studio.activePersonaName}'
                    : 'Personas',
              ),
            ),
            const SizedBox(width: 8),
            OutlinedButton.icon(
              onPressed: (!_busy && studio.srcReady && studio.targetReady)
                  ? _run3UpComparison
                  : null,
              icon: const Icon(Icons.grid_view_rounded, size: 16),
              label: const Text('3-Up Grid'),
            ),
            const SizedBox(width: 8),
            OutlinedButton.icon(
              onPressed: !_busy ? _openRecipesSheet : null,
              icon: const Icon(Icons.auto_stories_rounded, size: 16),
              label: const Text('Recipes'),
            ),
            const SizedBox(width: 8),
            OutlinedButton.icon(
              // Inspects whichever image is on the canvas right now. Before a swap there
              // was no way to see the input large enough to judge it.
              onPressed: (!_busy && studio.targetReady)
                  ? () => _openInspect(
                        (hasResult && !_peekOriginal
                                ? activeResultPath
                                : null) ??
                            activeTarget.path,
                        hasResult && !_peekOriginal
                            ? 'Target ${activeTarget.index + 1} result'
                            : 'Target ${activeTarget.index + 1}',
                        hasResult && !_peekOriginal
                            ? 'Zoom in to check the swap'
                            : 'Zoom in to check the photo before swapping',
                      )
                  : null,
              icon: const Icon(Icons.zoom_in_rounded, size: 16),
              label: const Text('Inspect'),
            ),
            if (hasResult) ...[
              const SizedBox(width: 8),
              OutlinedButton.icon(
                onPressed: !_busy ? _chainResultAsTarget : null,
                icon: const Icon(Icons.repeat_rounded, size: 16),
                label: const Text('Chain Swap'),
              ),
              const SizedBox(width: 8),
              OutlinedButton.icon(
                onPressed: !_busy ? _openProGradeSheet : null,
                icon: const Icon(Icons.color_lens_rounded, size: 16),
                label: const Text('Color Grade'),
              ),
              const SizedBox(width: 8),
              OutlinedButton.icon(
                onPressed: !_busy
                    ? () => _openResultDetails(
                        activeTarget.index,
                        activeResultPath,
                      )
                    : null,
                icon: const Icon(Icons.info_outline_rounded, size: 16),
                label: const Text('Details'),
              ),
              const SizedBox(width: 8),
              PopupMenuButton<String>(
                onSelected: (k) {
                  if (k == 'card') {
                    EngineBridge.shareStudioResult(
                      targetIndex: activeTarget.index,
                      mode: 'card',
                    );
                  } else if (k == 'result') {
                    EngineBridge.shareStudioResult(
                      targetIndex: activeTarget.index,
                      mode: 'result',
                    );
                  } else {
                    _exportArtifact(k, k);
                  }
                },
                itemBuilder: (_) => [
                  const PopupMenuItem(
                    value: 'card',
                    child: ListTile(
                      leading: Icon(Icons.compare_rounded),
                      title: Text('Share Before/After Card'),
                    ),
                  ),
                  const PopupMenuItem(
                    value: 'result',
                    child: ListTile(
                      leading: Icon(Icons.share_rounded),
                      title: Text('Share Swapped Image'),
                    ),
                  ),
                  const PopupMenuItem(
                    value: 'collage_2x',
                    child: ListTile(
                      leading: Icon(Icons.view_column_rounded),
                      title: Text('Export 2× Collage'),
                    ),
                  ),
                  const PopupMenuItem(
                    value: 'collage_grid',
                    child: ListTile(
                      leading: Icon(Icons.grid_view_rounded),
                      title: Text('Export 2×2 Contact Grid'),
                    ),
                  ),
                  const PopupMenuItem(
                    value: 'sticker_png',
                    child: ListTile(
                      leading: Icon(
                        Icons.face_retouching_natural_rounded,
                      ),
                      title: Text('Export Cutout Sticker PNG'),
                    ),
                  ),
                  const PopupMenuItem(
                    value: 'wipe_mp4',
                    child: ListTile(
                      leading: Icon(Icons.movie_filter_rounded),
                      title: Text('Export Wipe-Reveal MP4'),
                    ),
                  ),
                  if (hasBatch)
                    const PopupMenuItem(
                      value: 'batch_zip',
                      child: ListTile(
                        leading: Icon(Icons.folder_zip_rounded),
                        title: Text('Export Batch ZIP'),
                      ),
                    ),
                ],
                child: const Chip(
                  avatar: Icon(Icons.ios_share_rounded, size: 16),
                  label: Text('Pro Export ▾'),
                ),
              ),
            ],
          ],
        ),
      ),
    ],
        const SizedBox(height: 12),
      ],
    );

  Widget _buildViewportCard(
    ColorScheme cs,
    TargetItemInfo? target,
    String? resultPath,
    bool hasResult, {
    /// True when this card is the pinned bar above the scrolling controls rather than the
    /// first item inside them. The frame gets shorter so the controls still have room; every
    /// overlay, the split compare and the paint surface are the same widget either way.
    bool pinnedBar = false,
  }) {
    final targetPath = target?.path;
    final hasTarget = targetPath != null && File(targetPath).existsSync();

    return Card(
      clipBehavior: Clip.antiAlias,
      child: Column(
        children: [
          _PreviewFrame(
            ratio: pinnedBar ? 1.75 : 1.08,
            child: Container(
              color: cs.surfaceContainerLowest,
              child: !hasTarget
                  ? InkWell(
                      onTap: _busy
                          ? null
                          : () => _pickImages('target', multiple: true),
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
                                Icons.add_photo_alternate_rounded,
                                size: 34,
                                color: cs.primary,
                              ),
                            ),
                            const SizedBox(height: 12),
                            const Text(
                              'Tap to Pick Target Photo(s)',
                              style: TextStyle(
                                fontSize: 15,
                                fontWeight: FontWeight.w800,
                              ),
                            ),
                            const SizedBox(height: 4),
                            Text(
                              'Supports single portraits, group shots & multi-target batches',
                              style: TextStyle(
                                fontSize: 12,
                                color: cs.onSurfaceVariant,
                              ),
                            ),
                          ],
                        ),
                      ),
                    )
                  : LayoutBuilder(
                      builder: (context, constraints) {
                        final size = Size(
                          constraints.maxWidth,
                          constraints.maxHeight,
                        );
                        return PaintGestureSurface(
                          key: const ValueKey('studio-paint-surface'),
                          enabled: _brushMode && hasResult && !_busy,
                          onStart: (point) {
                            setState(() => _brushCursorLocal = point);
                            _handleBrushAt(point, size, force: true);
                          },
                          onMove: (point) {
                            setState(() => _brushCursorLocal = point);
                            _handleBrushAt(point, size);
                          },
                          onEnd: () {
                            if (mounted) {
                              setState(() {
                                _brushCursorLocal = null;
                                _lastBrushStrokeLocal = null;
                              });
                            }
                          },
                          child: GestureDetector(
                            onTapUp: _rescueMode
                                ? (d) => _handleRescueTap(d.localPosition, size)
                                : null,
                            child: Stack(
                              fit: StackFit.expand,
                              children: [
                                InteractiveViewer(
                                  transformationController: _zoomCtrl,
                                  minScale: 1.0,
                                  maxScale: 6.0,
                                  panEnabled: !_rescueMode && !_brushMode,
                                  child: SizedBox(
                                    width: size.width,
                                    height: size.height,
                                    child: Stack(
                                      fit: StackFit.expand,
                                      children: [
                                        Image.file(
                                          File(targetPath),
                                          key: ValueKey('tgt_$targetPath'),
                                          gaplessPlayback: true,
                                          fit: BoxFit.contain,
                                        ),
                                        if (hasResult && !_peekOriginal)
                                          _splitCompare && !_brushMode
                                              ? ClipRect(
                                                  clipper:
                                                      ScreenAlignedSplitClipper(
                                                        splitFraction:
                                                            _splitNotifier,
                                                        transformController:
                                                            _zoomCtrl,
                                                        viewportSize: size,
                                                      ),
                                                  child: Image.file(
                                                    File(resultPath!),
                                                    key: ValueKey(
                                                      'res_$resultPath',
                                                    ),
                                                    gaplessPlayback: true,
                                                    fit: BoxFit.contain,
                                                  ),
                                                )
                                              : Image.file(
                                                  File(resultPath!),
                                                  key: ValueKey(
                                                    'res_$resultPath',
                                                  ),
                                                  gaplessPlayback: true,
                                                  fit: BoxFit.contain,
                                                ),
                                        if (!_rescueMode &&
                                            !_brushMode &&
                                            target != null &&
                                            target.faces.length > 1)
                                          ..._buildFaceOverlayBoxes(
                                            cs,
                                            target,
                                            size,
                                          ),
                                      ],
                                    ),
                                  ),
                                ),

                                if (_brushMode && _brushCursorLocal != null)
                                  Positioned(
                                    left:
                                        _brushCursorLocal!.dx -
                                        (_brushRadius * 0.65),
                                    top:
                                        _brushCursorLocal!.dy -
                                        (_brushRadius * 0.65),
                                    child: IgnorePointer(
                                      child: Container(
                                        width: _brushRadius * 1.3,
                                        height: _brushRadius * 1.3,
                                        decoration: BoxDecoration(
                                          shape: BoxShape.circle,
                                          border: Border.all(
                                            color: _brushType == 0
                                                ? cs.primary
                                                : Colors.amberAccent,
                                            width: 2.0,
                                          ),
                                          color:
                                              (_brushType == 0
                                                      ? cs.primary
                                                      : Colors.amberAccent)
                                                  .withValues(alpha: 0.16),
                                        ),
                                      ),
                                    ),
                                  ),

                                if (hasResult &&
                                    _splitCompare &&
                                    !_peekOriginal &&
                                    !_brushMode)
                                  ValueListenableBuilder<double>(
                                    valueListenable: _splitNotifier,
                                    builder: (context, splitVal, _) {
                                      return Positioned(
                                        left:
                                            (size.width * splitVal).clamp(
                                              16.0,
                                              size.width - 16.0,
                                            ) -
                                            18,
                                        top: 0,
                                        bottom: 0,
                                        width: 36,
                                        child: GestureDetector(
                                          behavior: HitTestBehavior.opaque,
                                          onHorizontalDragUpdate: (d) {
                                            _splitNotifier.value =
                                                (_splitNotifier.value +
                                                        d.delta.dx / size.width)
                                                    .clamp(0.05, 0.95);
                                          },
                                          child: Stack(
                                            alignment: Alignment.center,
                                            children: [
                                              Container(
                                                width: 2,
                                                color: Colors.white.withValues(
                                                  alpha: 0.92,
                                                ),
                                              ),
                                              Container(
                                                width: 26,
                                                height: 26,
                                                decoration: BoxDecoration(
                                                  color: cs.primary,
                                                  shape: BoxShape.circle,
                                                  border: Border.all(
                                                    color: Colors.white,
                                                    width: 2,
                                                  ),
                                                ),
                                                child: const Icon(
                                                  Icons.compare_arrows_rounded,
                                                  size: 15,
                                                  color: Colors.white,
                                                ),
                                              ),
                                            ],
                                          ),
                                        ),
                                      );
                                    },
                                  ),

                                if (_rescueMode) ...[
                                  for (int i = 0; i < _rescuePts.length; i++)
                                    Positioned(
                                      left: _rescuePts[i].dx * size.width - 10,
                                      top: _rescuePts[i].dy * size.height - 10,
                                      child: Container(
                                        width: 20,
                                        height: 20,
                                        decoration: BoxDecoration(
                                          color: cs.primary,
                                          shape: BoxShape.circle,
                                          border: Border.all(
                                            color: Colors.white,
                                            width: 2,
                                          ),
                                        ),
                                        child: Center(
                                          child: Text(
                                            '${i + 1}',
                                            style: const TextStyle(
                                              fontSize: 10,
                                              fontWeight: FontWeight.w800,
                                              color: Colors.white,
                                            ),
                                          ),
                                        ),
                                      ),
                                    ),
                                  Positioned(
                                    top: 10,
                                    left: 10,
                                    right: 10,
                                    child: Center(
                                      child: Container(
                                        padding: const EdgeInsets.symmetric(
                                          horizontal: 12,
                                          vertical: 6,
                                        ),
                                        decoration: BoxDecoration(
                                          color: Colors.black.withValues(
                                            alpha: 0.72,
                                          ),
                                          borderRadius: BorderRadius.circular(
                                            999,
                                          ),
                                        ),
                                        child: Text(
                                          switch (_rescuePts.length) {
                                            0 => '3-Point Rescue: Tap Left Eye',
                                            1 => '3-Point Rescue: Tap Nose Tip',
                                            _ => '3-Point Rescue: Tap Left Mouth Corner',
                                          },
                                          style: const TextStyle(
                                            color: Colors.white,
                                            fontSize: 12,
                                            fontWeight: FontWeight.w700,
                                          ),
                                        ),
                                      ),
                                    ),
                                  ),
                                ],

                                if (target != null && !_rescueMode)
                                  Positioned(
                                    top: 10,
                                    left: 10,
                                    child: Container(
                                      padding: const EdgeInsets.symmetric(
                                        horizontal: 10,
                                        vertical: 5,
                                      ),
                                      decoration: BoxDecoration(
                                        color: Colors.black.withValues(
                                          alpha: 0.62,
                                        ),
                                        borderRadius: BorderRadius.circular(
                                          999,
                                        ),
                                      ),
                                      child: Text(
                                        _brushMode
                                            ? 'Brush Mode: Tap face edges to refine'
                                            : 'Target ${target.index + 1}/${widget.studio.targets.length} · ${hasResult ? (_peekOriginal ? 'Original' : 'Swapped') : (target.ready ? 'Aligned' : 'Needs Rescue')}',
                                        style: const TextStyle(
                                          color: Colors.white,
                                          fontSize: 11.2,
                                          fontWeight: FontWeight.w700,
                                        ),
                                      ),
                                    ),
                                  ),

                                Positioned(
                                  top: 10,
                                  right: 10,
                                  child: Row(
                                    children: [
                                      if (hasResult)
                                        GestureDetector(
                                          onTapDown: (_) => setState(
                                            () => _peekOriginal = true,
                                          ),
                                          onTapUp: (_) => setState(
                                            () => _peekOriginal = false,
                                          ),
                                          onTapCancel: () => setState(
                                            () => _peekOriginal = false,
                                          ),
                                          child: Container(
                                            padding: const EdgeInsets.symmetric(
                                              horizontal: 10,
                                              vertical: 6,
                                            ),
                                            decoration: BoxDecoration(
                                              color: Colors.black.withValues(
                                                alpha: 0.62,
                                              ),
                                              borderRadius:
                                                  BorderRadius.circular(999),
                                            ),
                                            child: const Row(
                                              mainAxisSize: MainAxisSize.min,
                                              children: [
                                                Icon(
                                                  Icons.visibility_rounded,
                                                  size: 14,
                                                  color: Colors.white,
                                                ),
                                                SizedBox(width: 4),
                                                Text(
                                                  'Peek',
                                                  style: TextStyle(
                                                    color: Colors.white,
                                                    fontSize: 11,
                                                    fontWeight: FontWeight.w700,
                                                  ),
                                                ),
                                              ],
                                            ),
                                          ),
                                        ),
                                      if (hasResult) ...[
                                        const SizedBox(width: 6),
                                        GestureDetector(
                                          onTap: () {
                                            setState(
                                              () => _splitCompare =
                                                  !_splitCompare,
                                            );
                                            _syncSwipeLock();
                                          },
                                          child: Container(
                                            padding: const EdgeInsets.symmetric(
                                              horizontal: 10,
                                              vertical: 6,
                                            ),
                                            decoration: BoxDecoration(
                                              color:
                                                  (_splitCompare
                                                          ? cs.primary
                                                          : Colors.black)
                                                      .withValues(alpha: 0.78),
                                              borderRadius:
                                                  BorderRadius.circular(999),
                                            ),
                                            child: Text(
                                              _splitCompare ? 'Split' : 'Full',
                                              style: const TextStyle(
                                                color: Colors.white,
                                                fontSize: 11,
                                                fontWeight: FontWeight.w700,
                                              ),
                                            ),
                                          ),
                                        ),
                                        if (target != null) ...[
                                          const SizedBox(width: 6),
                                          GestureDetector(
                                            onTap: () => _openResultDetails(
                                              target.index,
                                              resultPath,
                                            ),
                                            child: Container(
                                              padding: const EdgeInsets.all(6),
                                              decoration: BoxDecoration(
                                                color: Colors.black.withValues(
                                                  alpha: 0.68,
                                                ),
                                                shape: BoxShape.circle,
                                              ),
                                              child: const Icon(
                                                Icons.info_outline_rounded,
                                                size: 16,
                                                color: Colors.white,
                                              ),
                                            ),
                                          ),
                                          const SizedBox(width: 6),
                                          GestureDetector(
                                            onTap: () => _openZoomLightbox(
                                              target,
                                              resultPath!,
                                            ),
                                            child: Container(
                                              padding: const EdgeInsets.all(6),
                                              decoration: BoxDecoration(
                                                color: Colors.black.withValues(
                                                  alpha: 0.68,
                                                ),
                                                shape: BoxShape.circle,
                                              ),
                                              child: const Icon(
                                                Icons.fullscreen_rounded,
                                                size: 16,
                                                color: Colors.white,
                                              ),
                                            ),
                                          ),
                                        ],
                                      ],
                                    ],
                                  ),
                                ),
                              ],
                            ),
                          ),
                        );
                      },
                    ),
            ),
          ),

          if (hasTarget)
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
              color: cs.surfaceContainerHigh,
              child: Row(
                children: [
                  // 1.1.0.30: this row overflowed by 31 px at 320 px wide, because the pixel
                  // size and the face count are variable-width text and the buttons beside them
                  // are not. The text yields now; the buttons already sit in a scroll view, so
                  // nothing becomes unreachable.
                  Flexible(
                    child: Text(
                      '${target!.width}×${target.height}${target.faces.length > 1 ? ' · ${target.faces.length} faces' : ''}',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: TextStyle(
                        fontSize: 11.5,
                        color: cs.onSurfaceVariant,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                  const Spacer(),
                  if (target.needsManualRescue || _rescueMode)
                    TextButton.icon(
                      onPressed: () {
                        setState(() {
                          _rescueMode = !_rescueMode;
                          _rescuePts.clear();
                        });
                        _syncSwipeLock();
                      },
                      icon: const Icon(Icons.my_location_rounded, size: 15),
                      label: Text(
                        _rescueMode ? 'Cancel Rescue' : '3-Pt Rescue',
                      ),
                      style: TextButton.styleFrom(
                        visualDensity: VisualDensity.compact,
                      ),
                    ),
                  TextButton.icon(
                    onPressed: () =>
                        setState(() => _zoomCtrl.value = Matrix4.identity()),
                    icon: const Icon(Icons.fit_screen_rounded, size: 15),
                    label: const Text('Reset Zoom'),
                    style: TextButton.styleFrom(
                      visualDensity: VisualDensity.compact,
                    ),
                  ),
                  IconButton(
                    tooltip: 'Clear Active Target',
                    visualDensity: VisualDensity.compact,
                    icon: Icon(Icons.close_rounded, size: 17, color: cs.error),
                    onPressed: _busy
                        ? null
                        : () => _clearActiveTargetWithUndo(target.index),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }

  List<Widget> _buildFaceOverlayBoxes(
    ColorScheme cs,
    TargetItemInfo target,
    Size boxSize,
  ) {
    final imgW = target.width.toDouble();
    final imgH = target.height.toDouble();
    if (imgW <= 0 || imgH <= 0) return const [];
    final scale = (boxSize.width / imgW < boxSize.height / imgH)
        ? boxSize.width / imgW
        : boxSize.height / imgH;
    final drawW = imgW * scale;
    final drawH = imgH * scale;
    final offX = (boxSize.width - drawW) * 0.5;
    final offY = (boxSize.height - drawH) * 0.5;

    return target.faces.map((f) {
      final l = offX + f.left * drawW;
      final t = offY + f.top * drawH;
      final w = (f.right - f.left) * drawW;
      final h = (f.bottom - f.top) * drawH;
      final active = f.selected || _swapAllFaces;
      return Positioned(
        left: l,
        top: t,
        width: w,
        height: h,
        child: GestureDetector(
          onTap: _busy
              ? null
              : () async {
                  if (_swapAllFaces) {
                    final personas = await EngineBridge.listPersonas();
                    if (!mounted) return;
                    if (personas.isNotEmpty) {
                      await showModalBottomSheet(
                        context: context,
                        builder: (ctx) => SafeArea(
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              ListTile(
                                title: Text(
                                  'Assign Persona to Face #${f.index + 1}',
                                  style: const TextStyle(
                                    fontWeight: FontWeight.w800,
                                  ),
                                ),
                                trailing: TextButton(
                                  onPressed: () async {
                                    final snap =
                                        await EngineBridge.assignFacePersona(
                                          targetIndex: target.index,
                                          faceIndex: f.index,
                                          personaId: null,
                                        );
                                    widget.onStudioChanged(snap);
                                    if (ctx.mounted) Navigator.pop(ctx);
                                  },
                                  child: const Text('Default Source'),
                                ),
                              ),
                              for (final p in personas)
                                ListTile(
                                  leading: const Icon(Icons.badge_rounded),
                                  title: Text(p.name),
                                  onTap: () async {
                                    final snap =
                                        await EngineBridge.assignFacePersona(
                                          targetIndex: target.index,
                                          faceIndex: f.index,
                                          personaId: p.id,
                                        );
                                    widget.onStudioChanged(snap);
                                    if (ctx.mounted) Navigator.pop(ctx);
                                  },
                                ),
                            ],
                          ),
                        ),
                      );
                      return;
                    }
                  }
                  final snap = await EngineBridge.selectFace('target', f.index);
                  widget.onStudioChanged(snap);
                },
          child: Container(
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(10),
              border: Border.all(
                color: active
                    ? cs.primary
                    : Colors.white.withValues(alpha: 0.65),
                width: active ? 2.4 : 1.4,
              ),
            ),
            child: target.facePersonas.containsKey(f.index)
                ? Align(
                    alignment: Alignment.topLeft,
                    child: Container(
                      margin: const EdgeInsets.all(3),
                      padding: const EdgeInsets.symmetric(
                        horizontal: 5,
                        vertical: 1,
                      ),
                      decoration: BoxDecoration(
                        color: cs.primary,
                        borderRadius: BorderRadius.circular(6),
                      ),
                      child: Text(
                        'P${f.index + 1}',
                        style: TextStyle(
                          fontSize: 9,
                          fontWeight: FontWeight.w800,
                          color: cs.onPrimary,
                        ),
                      ),
                    ),
                  )
                : null,
          ),
        ),
      );
    }).toList();
  }

  Widget _buildTargetQueueStrip(ColorScheme cs, StudioSnapshot studio) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(12, 10, 12, 12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Wrap(
              spacing: 6,
              runSpacing: 4,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Icon(Icons.collections_rounded, size: 17, color: cs.primary),
                const SizedBox(width: 7),
                Text(
                  'Target Queue (${studio.targets.length})',
                  style: const TextStyle(
                    fontSize: 13.5,
                    fontWeight: FontWeight.w800,
                  ),
                ),
                if (studio.targets.length > 1)
                  SegmentedButton<String>(
                    style: SegmentedButton.styleFrom(
                      visualDensity: VisualDensity.compact,
                      padding: const EdgeInsets.symmetric(horizontal: 8),
                    ),
                    segments: const [
                      ButtonSegment(
                        value: 'fused',
                        label: Text('Fused', style: TextStyle(fontSize: 11)),
                      ),
                      ButtonSegment(
                        value: 'oneToOne',
                        label: Text('1-to-1', style: TextStyle(fontSize: 11)),
                      ),
                    ],
                    selected: {_batchMode},
                    onSelectionChanged: (s) =>
                        setState(() => _batchMode = s.first),
                  ),
                FilledButton.tonalIcon(
                  onPressed: _busy
                      ? null
                      : () => _pickImages('target', multiple: true),
                  icon: const Icon(Icons.add_rounded, size: 16),
                  label: const Text('Add', style: TextStyle(fontSize: 12)),
                  style: FilledButton.styleFrom(
                    visualDensity: VisualDensity.compact,
                  ),
                ),
              ],
            ),
            if (studio.targets.isNotEmpty) ...[
              const SizedBox(height: 10),
              SizedBox(
                height: 64,
                child: ListView.separated(
                  scrollDirection: Axis.horizontal,
                  itemCount: studio.targets.length,
                  separatorBuilder: (_, __) => const SizedBox(width: 8),
                  itemBuilder: (context, idx) {
                    final t = studio.targets[idx];
                    final selected = idx == studio.activeTargetIndex;
                    final thumbPath =
                        _activeResultByTarget[idx] ?? t.resultPath ?? t.path;
                    return GestureDetector(
                      onTap: _busy
                          ? null
                          : () async {
                              final snap = await EngineBridge.selectTargetIndex(
                                idx,
                              );
                              widget.onStudioChanged(snap);
                            },
                      child: Stack(
                        children: [
                          Container(
                            width: 60,
                            height: 64,
                            decoration: BoxDecoration(
                              borderRadius: BorderRadius.circular(12),
                              border: Border.all(
                                color: selected
                                    ? cs.primary
                                    : cs.outlineVariant,
                                width: selected ? 2.4 : 1,
                              ),
                            ),
                            child: ClipRRect(
                              borderRadius: BorderRadius.circular(10),
                              child: Image.file(
                                File(thumbPath),
                                fit: BoxFit.cover,
                              ),
                            ),
                          ),
                          if (t.resultPath != null ||
                              _activeResultByTarget.containsKey(idx) ||
                              t.batchStatus == 'rescue')
                            Positioned(
                              bottom: 4,
                              left: 4,
                              child: Container(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 4,
                                  vertical: 2,
                                ),
                                decoration: BoxDecoration(
                                  color:
                                      (t.resultPath != null ||
                                          _activeResultByTarget.containsKey(
                                            idx,
                                          ))
                                      ? const Color(0xFF10B981)
                                      : Colors.amber.shade700,
                                  borderRadius: BorderRadius.circular(999),
                                ),
                                child: Icon(
                                  (t.resultPath != null ||
                                          _activeResultByTarget.containsKey(
                                            idx,
                                          ))
                                      ? Icons.check_rounded
                                      : Icons.warning_amber_rounded,
                                  size: 10,
                                  color: Colors.white,
                                ),
                              ),
                            ),
                          Positioned(
                            top: 3,
                            right: 3,
                            child: GestureDetector(
                              onTap: _busy
                                  ? null
                                  : () async {
                                      final snap =
                                          await EngineBridge.removeItem(
                                            'target',
                                            idx,
                                          );
                                      _activeResultByTarget.remove(idx);
                                      widget.onStudioChanged(snap);
                                    },
                              child: Container(
                                padding: const EdgeInsets.all(2),
                                decoration: BoxDecoration(
                                  color: Colors.black.withValues(alpha: 0.72),
                                  shape: BoxShape.circle,
                                ),
                                child: const Icon(
                                  Icons.close_rounded,
                                  size: 11,
                                  color: Colors.white,
                                ),
                              ),
                            ),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              ),
            ],
          ],
        ),
      ),
    );
  }

  Widget _buildSourceDecks(ColorScheme cs, StudioSnapshot studio) {
    return Row(
      children: [
        Expanded(
          child: _SourceDeckCard(
            title: 'Sources (${studio.sources.length})',
            subtitle: 'Frontal identity fusion',
            icon: Icons.face_rounded,
            items: studio.sources,
            busy: _busy,
            onAdd: () => _pickImages('source', multiple: true),
            onPaste: () => _pasteClipboard('source'),
            onRemove: (i) async {
              final snap = await EngineBridge.removeItem('source', i);
              widget.onStudioChanged(snap);
            },
            onCycleFace: (item) async {
              if (item.faces.length <= 1) return;
              final nextFace = (item.selectedFaceIndex + 1) % item.faces.length;
              final snap = await EngineBridge.selectFace(
                'source',
                nextFace,
                itemIndex: item.index,
              );
              widget.onStudioChanged(snap);
            },
          ),
        ),
        const SizedBox(width: 10),
        Expanded(
          child: _SourceDeckCard(
            title: 'Side Faces (${studio.sides.length})',
            subtitle: 'Multi-angle profile',
            icon: Icons.face_retouching_natural_rounded,
            items: studio.sides,
            busy: _busy,
            onAdd: () => _pickImages('side', multiple: true),
            onRemove: (i) async {
              final snap = await EngineBridge.removeItem('side', i);
              widget.onStudioChanged(snap);
            },
          ),
        ),
      ],
    );
  }

  Widget _buildControlsCard(ColorScheme cs) {
    final caps = widget.capabilities;
    return Card(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(14, 12, 14, 12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            SingleChildScrollView(
              scrollDirection: Axis.horizontal,
              physics: const BouncingScrollPhysics(),
              child: Row(
                children: [
                  for (final p in [
                    ('balanced', 'Balanced (Default)'),
                    ('natural', 'Natural Skin'),
                    ('crisp', 'Crisp HD'),
                    ('identity', 'Identity Max'),
                  ])
                    Padding(
                      padding: const EdgeInsets.only(right: 6),
                      child: ChoiceChip(
                        label: Text(
                          p.$2,
                          style: const TextStyle(fontSize: 11.5),
                        ),
                        selected: _activePreset == p.$1,
                        onSelected: (_) => _applyQuickPreset(p.$1),
                      ),
                    ),
                ],
              ),
            ),
            const SizedBox(height: 8),
            Wrap(
              spacing: 8,
              runSpacing: 6,
              children: [
                FilterChip(
                  label: const Text('HD Restore'),
                  selected: _hdRestore,
                  onSelected: (v) => setState(() => _hdRestore = v),
                ),
                FilterChip(
                  label: const Text('Keep Glasses/Hair'),
                  selected: _keepOcclusion,
                  onSelected: (v) => setState(() => _keepOcclusion = v),
                ),
                FilterChip(
                  label: const Text('Swap All Faces'),
                  selected: _swapAllFaces,
                  onSelected: (v) => setState(() => _swapAllFaces = v),
                ),
                if (caps.hasUpscaler)
                  FilterChip(
                    label: const Text('4× Upscale Export'),
                    selected: _upscale4x,
                    onSelected: (v) => setState(() => _upscale4x = v),
                  ),
              ],
            ),
            const SizedBox(height: 6),
            InkWell(
              borderRadius: BorderRadius.circular(10),
              onTap: () => setState(() => _showTuning = !_showTuning),
              child: Padding(
                padding: const EdgeInsets.symmetric(vertical: 6),
                child: Row(
                  children: [
                    Icon(Icons.tune_rounded, size: 17, color: cs.primary),
                    const SizedBox(width: 8),
                    const Expanded(
                      child: Text(
                        'Fine-Tune Blending, Mask & Gaze',
                        style: TextStyle(
                          fontSize: 13,
                          fontWeight: FontWeight.w700,
                        ),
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
              const SizedBox(height: 4),
              _StudioSlider(
                label: 'Anti-Mosaic Smoothing',
                value: _antiMosaic,
                onChanged: (v) => setState(() => _antiMosaic = v),
              ),
              _StudioSlider(
                label: 'Identity Blend',
                value: _identityBlend,
                min: 0.35,
                onChanged: (v) => setState(() => _identityBlend = v),
              ),
              _StudioSlider(
                label: 'Skin Color Match',
                value: _skinMatch,
                onChanged: (v) => setState(() => _skinMatch = v),
              ),
              _StudioSlider(
                label: '3D Relight Match',
                value: _relight,
                onChanged: (v) => setState(() => _relight = v),
              ),
              _StudioSlider(
                label: 'Edge Feather',
                value: _feather,
                min: 0.15,
                onChanged: (v) => setState(() => _feather = v),
              ),
              Row(
                children: [
                  const Expanded(
                    child: Text(
                      'Mask Expand / Shrink',
                      style: TextStyle(
                        fontSize: 12.5,
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  ),
                  Text(
                    '${(_maskExpand * 100).round()}%',
                    style: TextStyle(
                      fontSize: 12,
                      fontWeight: FontWeight.w700,
                      color: cs.primary,
                    ),
                  ),
                ],
              ),
              Slider(
                value: _maskExpand.clamp(-0.25, 0.25),
                min: -0.25,
                max: 0.25,
                onChanged: (v) => setState(() => _maskExpand = v),
              ),
              _StudioSlider(
                label: 'Gaze / Eye Preserve',
                value: _gazePreserve,
                onChanged: (v) => setState(() => _gazePreserve = v),
              ),
              if (_hdRestore)
                _StudioSlider(
                  label: 'HD Restore Blend',
                  value: _restoreStrength,
                  onChanged: (v) => setState(() => _restoreStrength = v),
                ),
            ],
          ],
        ),
      ),
    );
  }

  /**
   * Where the two clocks differ, in one line.
   *
   * The studio shows two numbers that were never the same measurement: "Engine" is what the
   * native swap claimed, "Button to result" is wall clock around the whole call. Comparing
   * them across builds and concluding the engine slowed down is how a save-and-encode cost
   * gets mistaken for a model regression. This states the gap and names the phases that are
   * inside one clock and not the other, so the difference is read rather than guessed.
   *
   * Returns null when the gap is small enough to be noise, because a line that always
   * appears stops being read.
   */
  static String? clockGapLine(SwapTelemetry t, int? wallMs) {
    if (wallMs == null) return null;
    final wall = wallMs.toDouble();
    if (wall <= 0) return null;
    final accounted = t.mlKitMs + t.arcFaceMs + t.swapMs + t.maskMs +
        t.restoreMs + t.blendMs + t.encodeMs;
    final outside = wall - accounted;
    // Under a quarter second the split is measurement noise and most of it is Dart method
    // channel + bitmap copy, not engine work.
    if (outside < 250) return null;
    final frameShare = wall > 0 ? (accounted / wall * 100) : 0.0;
    return 'Wall ${(wall / 1000).toStringAsFixed(2)}s · engine phases '
        '${(accounted / 1000).toStringAsFixed(2)}s (${frameShare.toStringAsFixed(0)}%) · '
        'outside them ${(outside / 1000).toStringAsFixed(2)}s — ML Kit detection, engine '
        'warm-up, save/encode and the channel hop.';
  }

  Widget _buildTelemetryCard(ColorScheme cs, SwapTelemetry t) {
    return Card(
      child: InkWell(
        borderRadius: BorderRadius.circular(18),
        onTap: () => setState(() => _showTelemetry = !_showTelemetry),
        child: Padding(
          padding: const EdgeInsets.all(13),
          child: Column(
            children: [
              Row(
                children: [
                  Icon(Icons.speed_rounded, size: 17, color: cs.primary),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      'Engine ${(t.totalMs / 1000.0).toStringAsFixed(2)}s · ${t.swapperId} · ${t.usedGpu ? 'GLES blend' : 'CPU blend'}',
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: const TextStyle(
                        fontSize: 12.5,
                        fontWeight: FontWeight.w700,
                      ),
                    ),
                  ),
                  Icon(
                    _showTelemetry
                        ? Icons.expand_less_rounded
                        : Icons.expand_more_rounded,
                    size: 18,
                  ),
                ],
              ),
              if (identical(_wallTimedTelemetry, t) &&
                  clockGapLine(t, _wallTimeMs) != null) ...[
                const SizedBox(height: 6),
                Text(
                  clockGapLine(t, _wallTimeMs)!,
                  style: TextStyle(
                    fontSize: 11.2,
                    color: cs.onSurfaceVariant,
                    height: 1.4,
                  ),
                ),
              ],
              if (_showTelemetry) ...[
                const SizedBox(height: 8),
                if (identical(_wallTimedTelemetry, t) &&
                    _wallTimeMs != null) ...[
                  Text(
                    'Button to result: ${(_wallTimeMs! / 1000.0).toStringAsFixed(2)}s (includes app and save work).',
                    style: TextStyle(
                      fontSize: 11.2,
                      color: cs.onSurfaceVariant,
                      height: 1.4,
                    ),
                  ),
                  const SizedBox(height: 4),
                ],
                Text(
                  'ML Kit ${t.mlKitMs.toStringAsFixed(0)}ms · ArcFace ${t.arcFaceMs.toStringAsFixed(0)}ms · '
                  'Swap ${t.swapMs.toStringAsFixed(0)}ms · Mask ${t.maskMs.toStringAsFixed(0)}ms · '
                  'Restore ${t.restoreMs.toStringAsFixed(0)}ms · Blend ${t.blendMs.toStringAsFixed(0)}ms · '
                  'Encode ${t.encodeMs.toStringAsFixed(0)}ms\n${t.executionMode}',
                  style: TextStyle(
                    fontSize: 11.2,
                    color: cs.onSurfaceVariant,
                    height: 1.4,
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}

/// The picture area of the Studio preview.
///
/// A UI pass in 1.1.0.30 turned Studio from one long `ListView` into a pinned preview above
/// the same `SectionedWorkspace` that Video and V2 already use, because the picture could
/// scroll away while you looked for a slider - the owner's "scroll forever and lose track"
/// report, still unfixed on this one tab.
///
/// The pinned copy cannot keep the 1.08 near-square frame the in-flow card had: on a 320 px
/// phone that leaves no room for the controls underneath. So the ratio is a parameter, the
/// overlay stack is untouched, and `test/studio_sections_test.dart` pins both the ratio
/// per placement and the fact that only one preview exists on screen.
class _PreviewFrame extends StatelessWidget {
  const _PreviewFrame({required this.ratio, required this.child});

  final double ratio;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return AspectRatio(
      aspectRatio: ratio,
      child: SizedBox.expand(child: child),
    );
  }
}

class _SourceDeckCard extends StatelessWidget {
  final String title;
  final String subtitle;
  final IconData icon;
  final List<SourceItemInfo> items;
  final bool busy;
  final VoidCallback onAdd;
  final VoidCallback? onPaste;
  final ValueChanged<int> onRemove;
  final ValueChanged<SourceItemInfo>? onCycleFace;

  const _SourceDeckCard({
    required this.title,
    required this.subtitle,
    required this.icon,
    required this.items,
    required this.busy,
    required this.onAdd,
    this.onPaste,
    required this.onRemove,
    this.onCycleFace,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(11),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(icon, size: 16, color: cs.primary),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    title,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(
                      fontSize: 12.8,
                      fontWeight: FontWeight.w800,
                    ),
                  ),
                ),
                if (onPaste != null) ...[
                  InkWell(
                    borderRadius: BorderRadius.circular(8),
                    onTap: busy ? null : onPaste,
                    child: Padding(
                      padding: const EdgeInsets.all(3),
                      child: Icon(
                        Icons.content_paste_rounded,
                        size: 14,
                        color: cs.onSurfaceVariant,
                      ),
                    ),
                  ),
                  const SizedBox(width: 4),
                ],
                InkWell(
                  borderRadius: BorderRadius.circular(8),
                  onTap: busy ? null : onAdd,
                  child: Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 7,
                      vertical: 3,
                    ),
                    decoration: BoxDecoration(
                      color: cs.primary.withValues(alpha: 0.16),
                      borderRadius: BorderRadius.circular(8),
                    ),
                    child: Icon(Icons.add_rounded, size: 16, color: cs.primary),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 8),
            if (items.isEmpty)
              InkWell(
                borderRadius: BorderRadius.circular(10),
                onTap: busy ? null : onAdd,
                child: Container(
                  height: 54,
                  width: double.infinity,
                  decoration: BoxDecoration(
                    color: cs.surfaceContainerHigh,
                    borderRadius: BorderRadius.circular(10),
                    border: Border.all(
                      color: cs.outlineVariant.withValues(alpha: 0.6),
                    ),
                  ),
                  child: Center(
                    child: Text(
                      subtitle,
                      style: TextStyle(
                        fontSize: 11.2,
                        color: cs.onSurfaceVariant,
                      ),
                    ),
                  ),
                ),
              )
            else
              SizedBox(
                height: 54,
                child: ListView.separated(
                  scrollDirection: Axis.horizontal,
                  itemCount: items.length,
                  separatorBuilder: (_, __) => const SizedBox(width: 7),
                  itemBuilder: (context, idx) {
                    final item = items[idx];
                    return GestureDetector(
                      onTap: onCycleFace != null
                          ? () => onCycleFace!(item)
                          : null,
                      child: Stack(
                        children: [
                          Container(
                            width: 50,
                            height: 54,
                            decoration: BoxDecoration(
                              borderRadius: BorderRadius.circular(10),
                              border: Border.all(
                                color: item.ready
                                    ? const Color(0xFF10B981)
                                    : cs.error,
                                width: 1.5,
                              ),
                            ),
                            child: ClipRRect(
                              borderRadius: BorderRadius.circular(8),
                              child: Image.file(
                                File(item.path),
                                fit: BoxFit.cover,
                              ),
                            ),
                          ),
                          if (item.faces.length > 1)
                            Positioned(
                              bottom: 3,
                              left: 3,
                              child: Container(
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 4,
                                  vertical: 1,
                                ),
                                decoration: BoxDecoration(
                                  color: Colors.black.withValues(alpha: 0.72),
                                  borderRadius: BorderRadius.circular(6),
                                ),
                                child: Text(
                                  '${item.selectedFaceIndex + 1}/${item.faces.length}',
                                  style: const TextStyle(
                                    color: Colors.white,
                                    fontSize: 9,
                                    fontWeight: FontWeight.w700,
                                  ),
                                ),
                              ),
                            ),
                          Positioned(
                            top: 2,
                            right: 2,
                            child: GestureDetector(
                              onTap: busy ? null : () => onRemove(idx),
                              child: Container(
                                padding: const EdgeInsets.all(2),
                                decoration: BoxDecoration(
                                  color: Colors.black.withValues(alpha: 0.72),
                                  shape: BoxShape.circle,
                                ),
                                child: const Icon(
                                  Icons.close_rounded,
                                  size: 10,
                                  color: Colors.white,
                                ),
                              ),
                            ),
                          ),
                        ],
                      ),
                    );
                  },
                ),
              ),
          ],
        ),
      ),
    );
  }
}

class _StudioSlider extends StatelessWidget {
  final String label;
  final double value;
  final double min;
  final ValueChanged<double> onChanged;

  const _StudioSlider({
    required this.label,
    required this.value,
    this.min = 0.0,
    required this.onChanged,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Column(
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                label,
                style: const TextStyle(
                  fontSize: 12.5,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
            Text(
              '${(value * 100).round()}%',
              style: TextStyle(
                fontSize: 12,
                fontWeight: FontWeight.w700,
                color: cs.primary,
              ),
            ),
          ],
        ),
        Slider(
          value: value.clamp(min, 1.0),
          min: min,
          max: 1.0,
          onChanged: onChanged,
        ),
      ],
    );
  }
}

class _GradeSliderRow extends StatelessWidget {
  final String label;
  final double value;
  final double min;
  final double max;
  final ValueChanged<double> onChanged;

  const _GradeSliderRow({
    required this.label,
    required this.value,
    required this.min,
    required this.max,
    required this.onChanged,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Column(
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                label,
                style: const TextStyle(
                  fontSize: 12,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
            Text(
              value.toStringAsFixed(2),
              style: TextStyle(
                fontSize: 11.5,
                fontWeight: FontWeight.w700,
                color: cs.primary,
              ),
            ),
          ],
        ),
        Slider(
          value: value.clamp(min, max),
          min: min,
          max: max,
          onChanged: onChanged,
        ),
      ],
    );
  }
}
