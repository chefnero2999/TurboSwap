import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../widgets/render_clock_bar.dart';
import '../widgets/section_panels.dart';
import '../widgets/trim_bar.dart';
import '../widgets/video_face_lock.dart';

import '../widgets/side_by_side_viewer.dart';
import '../widgets/v2_video_player.dart';
import '../widgets/result_details_sheet.dart';

/// Separate V2 face-swap workflow, independent from the original engine.
/// Turns the frame counts into a sentence that says WHY a frame was not swapped.
///
/// The owner's report after build 111a: "it's rendering the target video on target video instead
/// of source image over target video". Before this, the strip said
/// `434 processed · 2 swapped · 432 unchanged` and stopped. That number is true and useless: it
/// cannot distinguish "no face was found in 432 frames" from "a face was found and the blend
/// produced nothing", and those two faults have nothing in common - one is detection, the other
/// is compositing. The job now counts all four reasons (V2VideoFrame.unchangedReason), the
/// detector counts travel to Dart in `detectorCounts`, and this decides what to show.
///
/// Kept as a pure function so it can be tested without a render, a device or a model file.
class V2SwapCounter {
  const V2SwapCounter._();

  /// Labels in the order they are worth reading. NO_FACE first because it is the one that means
  /// the swap never ran at all; UNKNOWN last because it means the reason was not recorded.
  static const List<({String key, String label})> _reasons = [
    (key: 'unchanged_NO_FACE', label: 'no face'),
    (key: 'unchanged_COMPOSITE_EMPTY', label: 'blend empty'),
    (key: 'unchanged_COMPOSITE_UNCHANGED', label: 'blend changed nothing'),
    (key: 'unchanged_UNKNOWN', label: 'reason not recorded'),
  ];

  /// A short parenthetical, or an empty string when there is nothing honest to add.
  ///
  /// Returns '' while a render is still early (no counts yet, or nothing unchanged) so the strip
  /// does not grow a permanent "0 no face" that trains the eye to ignore it.
  static String reasonLine(int frames, int swapped, Object? detectorCounts) {
    if (frames <= 0 || swapped >= frames) return '';
    if (detectorCounts is! Map) return '';
    final parts = <String>[];
    for (final r in _reasons) {
      final v = detectorCounts[r.key];
      final n = v is num ? v.toInt() : 0;
      if (n > 0) parts.add('${r.label} $n');
    }
    if (parts.isEmpty) return '';
    return '\nwhy: ${parts.join(' · ')}';
  }
}

class V2SwapScreen extends StatefulWidget {
  final bool isVisible;
  final VoidCallback? onOpenModelsHub;
  /// Called when this screen needs the tab page to stop swiping (while painting) and
  /// when it no longer does. The shell locks the page while any screen reports true.
  final ValueChanged<bool>? onTabSwipeLockChanged;
  const V2SwapScreen({super.key, this.isVisible = true, this.onOpenModelsHub, this.onTabSwipeLockChanged});

  @override
  State<V2SwapScreen> createState() => _V2SwapScreenState();
}

class _V2SwapScreenState extends State<V2SwapScreen> {
  static const _channel = MethodChannel('com.neroturbo.swap/v2');
  Map<dynamic, dynamic> _state = const {};
  String? _busyRole;
  String? _message;
  Uint8List? _renderPreview;
  String? _renderInfo;
  Map<dynamic, dynamic> _modelStatus = const {};
  Timer? _videoPoll;
  Map<dynamic, dynamic> _video = const {};
  // Build 115: ON by default, because face detection was measured at ~248 ms/frame - roughly
  // 110 s of a 190 s render on a 15 s clip. These are the only two switches that attack that
  // cost without touching output resolution or frame rate, both of which the owner has ruled
  // out as levers. Each is independently adjustable, so if a face is missed the culprit is
  // known and one switch away.
  bool _fastDetector = true;
  bool _smallDetectorInput = true;
  bool _livePreview = true;
  bool _preserveMaskGaps = false;
  bool _preserveTargetMouth = false;
  bool _wideTargetMouth = false;
  // Face-mask crop, the same four sliders the desktop maskers have: percent of the face crop
  // removed from each side. Pulling bottom down stops the mouth and chin being rendered.
  double _cropTop = 0;
  double _cropBottom = 0;
  double _cropLeft = 0;
  double _cropRight = 0;
  bool _releaseVideoPreparation = false;
  bool _measurePerformance = false;
  /// Build 115 diagnostic. Writes one frame's mask/alpha/composite PNGs so the "source shows
  /// through" question can be answered by looking instead of guessing. Off by default.
  bool _blendDump = false;
  bool _protectForeground = false;
  int _modelThreads = 4;
  bool _photoMode = false;
  bool _lockFirstFace = false;
  // Picked faces for the V2 video lock (up to three; see video_face_lock.dart). Empty = largest-face rule.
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
      ? 'Face lock: face ${_locks.first.faceNumber} (frame ${formatLockTime(_lockTimeMs)})'
      : 'Face lock: ${_locks.length} faces locked';
  /// Hands the eyebrow / lash band back to the target frame. See V2EyeBandMask.
  ///
  /// Build 114: off by default. It was on, and the owner's report is that it "only makes
  /// matters worse" - the band can carry the target's own brows through a frame where the swap
  /// moved them, which reads as a hole in the new face. Off means the swap owns the whole face;
  /// the switch is still here for anyone who wants the old behaviour back.
  bool _eyeGuard = false;
  /// Trim window in milliseconds. length 0 means "the whole clip": trimming is opt-in, so a
  /// user who never touches this gets exactly the behaviour they had before.
  /// Wall clock for the whole job, started on the button press rather than on the first
  /// progress event, so setup and warm-up are inside the number the user actually feels.
  final Stopwatch _renderClock = Stopwatch();
  Duration? _lastRenderDuration;
  String? _lastEndedBecause;
  int _trimStartMs = 0;
  int _trimLengthMs = 0;

  bool _smoothLandmarks = false;
  /// Turned-angle tracking is on by default: a head that stays at a steep yaw used to be
  /// dropped for the whole shot, which is the bug this toggle fixes.
  bool _recoverPartialLandmarks = true;
  bool _allowReacquire = false;
  bool _stoppingToSave = false;
  bool _cancellingVideo = false;
  // Set when a cancel was sent but the render has not confirmed a stop in time.
  bool _cancelStuck = false;
  Timer? _cancelWatchdog;
  Map<String, dynamic>? _frozenPreview;
  final TransformationController _comparisonZoom = TransformationController();
  bool _renderAllowReacquire = false;
  int _revision = 0;

  void _clearRenderPreview() {
    final bytes = _renderPreview;
    if (bytes != null) MemoryImage(bytes).evict();
    _renderPreview = null;
    _renderInfo = null;
  }

  /// Clears every selected photo but keeps the imported clip, so faces can be swapped
  /// without re-picking the video. Confirmed first: it is destructive and there is no undo.
  Future<void> _resetV2Photos() async {
    if (_busyRole != null) return;
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Clear all photos?'),
        content: const Text(
          'Removes the target and all source photos from this tab. The clip stays. '
          'Cannot be undone.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Keep them'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Clear photos'),
          ),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    setState(() => _busyRole = 'resetPhotos');
    try {
      final res = await _channel.invokeMapMethod<dynamic, dynamic>('resetV2Images');
      if (!mounted) return;
      final state = res?['state'];
      setState(() {
        if (state is Map) _state = Map<dynamic, dynamic>.from(state);
        _message = 'Photos cleared.';
      });
    } on PlatformException catch (e) {
      if (mounted) setState(() => _message = e.message ?? 'Could not clear the photos.');
    } finally {
      if (mounted) setState(() => _busyRole = null);
    }
  }

  /// Removes the imported clip and its render, leaving the photos in place.
  Future<void> _resetV2Video() async {
    if (_busyRole != null) return;
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Remove the clip?'),
        content: const Text(
          'Removes the clip and any result. Your photos stay, and nothing is '
          'deleted from your device.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Keep it'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Remove clip'),
          ),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    setState(() => _busyRole = 'resetVideo');
    try {
      await _channel.invokeMapMethod<dynamic, dynamic>('resetV2Video');
      if (!mounted) return;
      setState(() {
        _video = const <dynamic, dynamic>{};
        _trimStartMs = 0;
        _trimLengthMs = 0;
        _message = 'Clip removed.';
      });
      _clearFrozenPreview();
      _clearRenderPreview();
    } on PlatformException catch (e) {
      if (mounted) setState(() => _message = e.message ?? 'Could not remove the clip.');
    } finally {
      if (mounted) setState(() => _busyRole = null);
    }
  }

  /// Clears both photos and clip in one confirmed step. Backed by the two handlers above
  /// rather than a third native method, so there is one implementation of each wipe.
  Future<void> _hardResetV2() async {
    if (_busyRole != null) return;
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Reset the V2 tab?'),
        content: const Text(
          'Clears the target, all source photos, the clip and the preview, and puts every '
          'switch back to default. Nothing is deleted from your device. Cannot be undone.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Reset tab'),
          ),
        ],
      ),
    );
    if (ok != true || !mounted) return;
    setState(() => _busyRole = 'hardReset');
    try {
      await _channel.invokeMapMethod<dynamic, dynamic>('resetV2Images');
      await _channel.invokeMapMethod<dynamic, dynamic>('resetV2Video');
      if (!mounted) return;
      setState(() {
        _state = const <dynamic, dynamic>{};
        _video = const <dynamic, dynamic>{};
        _trimStartMs = 0;
        _trimLengthMs = 0;
        // Switches back to their declared defaults — the values at the top of this class, not
        // a second copy someone has to remember to update alongside them.
        _fastDetector = false;
        _smallDetectorInput = false;
        _livePreview = true;
        _preserveMaskGaps = false;
        _preserveTargetMouth = false;
        _wideTargetMouth = false;
        _cropTop = 0;
        _cropBottom = 0;
        _cropLeft = 0;
        _cropRight = 0;
        _releaseVideoPreparation = false;
        _measurePerformance = false;
        _protectForeground = false;
        _modelThreads = 4;
        _lockFirstFace = false;
        _locks = [];
        // These two must match their declarations at the top of the State. They said `true`
        // here while the fields say `false`, so "Reset" silently switched smoothing and
        // partial-landmark recovery ON -- the opposite of what a reset promises, and the
        // likely cause of V2 landmarks feeling different after a reset than after a restart.
        _smoothLandmarks = false;
        _recoverPartialLandmarks = true;
        _allowReacquire = false;
        _renderAllowReacquire = false;
        _message = 'V2 tab reset.';
      });
      _clearFrozenPreview();
      _clearRenderPreview();
    } on PlatformException catch (e) {
      if (mounted) setState(() => _message = e.message ?? 'Could not reset the tab.');
    } finally {
      if (mounted) setState(() => _busyRole = null);
    }
  }

  void _clearFrozenPreview() {
    final frozen = _frozenPreview;
    _frozenPreview = null;
    if (frozen == null) return;
    for (final key in ['original', 'processed']) {
      final bytes = frozen[key];
      if (bytes is Uint8List) {
        MemoryImage(bytes).evict();
        bytes.fillRange(0, bytes.length, 0);
      }
    }
  }

  void _evictLivePreview() {
    final preview = _video['livePreview'];
    if (preview is Map) {
      for (final key in ['original', 'processed']) {
        final bytes = preview[key];
        if (bytes is Uint8List) MemoryImage(bytes).evict();
      }
    }
  }

  List<String> get _sourceRoles {
    final roles = _state.keys
        .whereType<String>()
        .where(
          (role) =>
              (role == 'source' ||
                  RegExp(r'^source(?:[2-9]|[1-9][0-9]+)$').hasMatch(role)) &&
              _state[role] != null,
        )
        .toList();
    int number(String role) =>
        role == 'source' ? 1 : int.parse(role.substring(6));
    roles.sort((a, b) => number(a).compareTo(number(b)));
    return roles;
  }

  String get _nextSourceRole {
    final roles = _sourceRoles.toSet();
    var index = 1;
    while (roles.contains(index == 1 ? 'source' : 'source$index')) {
      index++;
    }
    return index == 1 ? 'source' : 'source$index';
  }

  void _evictPreviews() {
    for (final role in [..._sourceRoles, 'target']) {
      final slot = _state[role];
      final bytes = slot is Map ? slot['thumbnail'] : null;
      if (bytes is Uint8List) MemoryImage(bytes).evict();
    }
  }

  @override
  void dispose() {
    // A crop-slider drag that is interrupted by leaving the tab would otherwise leave the
    // shell's page view locked, which presents as the whole app refusing to swipe.
    widget.onTabSwipeLockChanged?.call(false);
    _evictPreviews();
    _evictLivePreview();
    _clearFrozenPreview();
    _clearRenderPreview();
    _videoPoll?.cancel();
    _comparisonZoom.dispose();
    if (_busyRole == 'video') {
      unawaited(
        _channel
            .invokeMapMethod<dynamic, dynamic>('cancelVideo')
            .catchError((Object _) => null),
      );
    }
    super.dispose();
  }

  @override
  void initState() {
    super.initState();
    _loadState();
    _refreshModels();
    _refreshVideo();
  }

  @override
  void didUpdateWidget(covariant V2SwapScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.isVisible && !oldWidget.isVisible) _refreshModels();
  }

  Future<void> _refreshModels() async {
    try {
      final status = await _channel.invokeMapMethod<dynamic, dynamic>(
        'modelStatus',
      );
      if (!mounted || status == null) return;
      setState(() {
        _modelStatus = status;
        if (status['protectionPresent'] != true) _protectForeground = false;
      });
    } on PlatformException {
      /* model status will be retried */
    } on MissingPluginException {
      /* unsupported platform */
    }
  }

  Future<void> _refreshVideo() async {
    try {
      final status = await _channel.invokeMapMethod<dynamic, dynamic>(
        'videoStatus',
      );
      if (!mounted || status == null) return;
      _evictLivePreview();
      setState(() => _video = status);
    } on PlatformException {
      /* retried during rendering */
    } on MissingPluginException {
      /* unsupported platform */
    }
  }

  Future<void> _pickVideo() async {
    if (_busyRole != null) return;
    setState(() {
      _busyRole = 'videoPicker';
      _message = null;
    });
    try {
      final response = await _channel.invokeMapMethod<dynamic, dynamic>(
        'pickVideo',
      );
      if (!mounted) return;
      if (response?['state'] is Map) {
        setState(() {
          _video = response!['state'] as Map<dynamic, dynamic>;
        });
        // A newly imported clip arrives while the *previous* clip's trim state is still in
        // place, and the preview only ever refreshed from the trim slider's onChangeEnd. Until
        // the slider was touched the user was looking at a frame from the old clip. Reset the
        // trim to the new clip, so importing stands on its own instead of waiting to be poked.
        _trimStartMs = 0;
        _trimLengthMs = 0;
      }
      if (response?['error'] != null) {
        setState(() => _message = response!['error'].toString());
      }
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => _message = e.message ?? 'Could not select this video.');
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() => _message = 'V2 video selection is unavailable.');
      }
    } finally {
      if (mounted) setState(() => _busyRole = null);
    }
  }

  Future<void> _renderVideo({bool testClip = false}) async {
    if (_busyRole != null) return;
    _renderClock
      ..reset()
      ..start();
    _lastEndedBecause = null;
    _clearFrozenPreview();
    setState(() {
      _busyRole = 'video';
      _message = null;
      _stoppingToSave = false;
      _cancellingVideo = false;
      _renderAllowReacquire = _lockFirstFace && _allowReacquire;
    });
    _videoPoll?.cancel();
    _videoPoll = Timer.periodic(
      const Duration(seconds: 1),
      (_) => _refreshVideo(),
    );
    try {
      final response = await _channel.invokeMapMethod<dynamic, dynamic>(
        'renderVideo',
        {
          'testClip': testClip,
          // 0 length means "no trim". The engine treats anything under 400 ms as absent
          // too, so a stray slider value cannot ask for a one-frame render.
          'trimStartMs': _trimStartMs,
          'trimLengthMs': _trimLengthMs,
          'lockFirstFace': _lockFirstFace,
          'lockFaceKps': _lockFirstFace ? _lockKps : null,
          'lockFaceEmbedding': _lockFirstFace ? _lockEmb : null,
          'lockFaceEmbeddings': _lockFirstFace && _locks.isNotEmpty ? _lockEmbs : null,
          'smoothLandmarks': _smoothLandmarks,
          'recoverPartialLandmarks':
              !_lockFirstFace && _recoverPartialLandmarks,
          'allowReacquire': _lockFirstFace && _allowReacquire,
          'livePreview': _livePreview,
          'fastDetector': _fastDetector,
          'smallDetectorInput': _smallDetectorInput,
          'preserveMaskGaps': _preserveMaskGaps,
          'preserveTargetMouth': _preserveTargetMouth,
          'wideTargetMouth': _preserveTargetMouth && _wideTargetMouth,
          'cropTop': _cropTop,
          'cropBottom': _cropBottom,
          'cropLeft': _cropLeft,
          'cropRight': _cropRight,
          'releaseVideoPreparation': _releaseVideoPreparation,
          'measurePerformance': _measurePerformance,
          'protectForeground': _protectForeground,
          'modelThreads': _modelThreads,
        'eyeGuard': _eyeGuard,
        },
      );
      // The call has returned, so the render is over. Clear the cancelling flag here rather
      // than relying on the finally block: the button must stop saying "Cancelling…" the
      // instant the native side confirms, not one poll tick later.
      _cancellingVideo = false;
      if (mounted) {
        setState(
          () => _message = response?['cancelled'] == true
              ? (response?['saveUncertain'] == true
                    ? 'Cancelled while saving. Check App Gallery first: it may have saved.'
                    : 'V2 video cancelled.')
              : response?['savedToAppGallery'] == true
              ? (response?['testClip'] == true
                    ? 'Short V2 test clip saved to App Gallery.'
                    : response?['partial'] == true
                    ? 'Partial V2 video saved to App Gallery.'
                    : 'V2 video saved to App Gallery. Export it to your phone gallery from there.')
              : (response?['saveError']?.toString() ??
                    'Video rendered, but saving failed. Retry the save before leaving.'),
        );
      }
    } on PlatformException catch (e) {
      // STALE_BUILD is the revision-marker refusal from RevisionScrubmer, not a render
      // failure. It arrives before any frame is touched, so it must not be reported as
      // "V2 video failed" - that wording is what let a wrong APK look like a wrong fix.
      if (mounted) {
        final stale = e.code == 'STALE_BUILD';
        setState(() => _message = e.message ?? 'V2 video failed.');
        if (stale) {
          ScaffoldMessenger.of(context).showSnackBar(
            SnackBar(
              duration: const Duration(seconds: 10),
              content: Text(e.message ?? 'Stale build — install the current APK.'),
            ),
          );
        }
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() => _message = 'V2 video is unavailable in this build.');
      }
    } finally {
      _videoPoll?.cancel();
      await _refreshVideo();
      _clearFrozenPreview();
      // Freeze the wall time before clearing busy, so the clock bar keeps showing what the
      // job actually cost instead of resetting to the next job's zero.
      _renderClock.stop();
      _lastRenderDuration = _renderClock.elapsed;
      _lastEndedBecause = _stoppingToSave
          ? 'stopped and saved part'
          : (_cancellingVideo ? 'cancelled' : null);
      if (mounted) setState(() => _busyRole = null);
    }
  }

  /// If the render has not returned 20 s after a cancel, let the owner release the screen.
  /// The native job keeps its own cancel requests running; this only stops the tab being locked.
  void _armCancelWatchdog() {
    _cancelWatchdog?.cancel();
    _cancelWatchdog = Timer(const Duration(seconds: 20), () {
      if (!mounted || !_cancellingVideo || _busyRole != 'video') return;
      setState(() {
        _cancelStuck = true;
        _message = 'Still stopping. Press Release screen if it does not finish.';
      });
    });
  }

  void _releaseStuckRender() {
    _cancelWatchdog?.cancel();
    _videoPoll?.cancel();
    setState(() {
      _busyRole = null;
      _cancellingVideo = false;
      _cancelStuck = false;
      _message = 'Screen released before the render confirmed it stopped. '
          'Check App Gallery; the output may be partial.';
    });
    _refreshVideo();
  }

  /// Whole-video duration in milliseconds. The native snapshot sends durationUs, so read both.
  int _videoDurationMs() {
    final ms = _video['durationMs'];
    if (ms is num) return ms.toInt();
    final us = _video['durationUs'];
    if (us is num) return us.toInt() ~/ 1000;
    return 0;
  }

  Future<void> _cancelVideo() async {
    if (_cancellingVideo) return;
    setState(() {
      _cancellingVideo = true;
      _cancelStuck = false;
      _message = 'Cancelling…';
    });
    try {
      final result = await _channel.invokeMapMethod<dynamic, dynamic>(
        'cancelVideo',
      );
      if (!mounted) return;
      if (result?['saveUncertain'] == true) {
        setState(
          () => _message = 'Cancelling during save. Check App Gallery before retrying; the save may still finish.',
        );
      } else if (result?['requested'] != true) {
        // Nothing was running by the time the request arrived. Saying so is better than a
        // button that appears to have done nothing.
        setState(() {
          _cancellingVideo = false;
          _message = 'Nothing was rendering.';
        });
      } else if (_busyRole == 'video') {
        _armCancelWatchdog();
        setState(
          () => _message =
              'Cancelling. The frame in progress finishes, then the render stops and '
              'nothing is saved.',
        );
      }
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() {
          _cancellingVideo = false;
          _message = e.message ?? 'Could not request cancellation.';
        });
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() {
          _cancellingVideo = false;
          _message = 'Cancellation is unavailable.';
        });
      }
    }
  }

  Future<void> _stopAndSaveVideo() async {
    try {
      await _channel.invokeMethod<void>('stopAndSaveVideo');
      if (mounted) setState(() => _stoppingToSave = true);
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => _message = e.message ?? 'Could not stop and save.');
      }
    } on MissingPluginException {
      if (mounted) setState(() => _message = 'Partial saving is unavailable.');
    }
  }

  Future<void> _saveVideo() async {
    if (_busyRole != null) return;
    setState(() {
      _busyRole = 'videoSave';
      _message = null;
    });
    try {
      await _channel.invokeMapMethod<dynamic, dynamic>('saveVideo');
      if (mounted) {
        setState(
          () => _message = 'V2 video saved to App Gallery. Export to your phone gallery from there if you choose.',
        );
      }
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => _message = e.message ?? 'Could not save the V2 video.');
      }
    } on MissingPluginException {
      if (mounted) {
        setState(
          () => _message = 'V2 video saving is unavailable in this build.',
        );
      }
    } finally {
      await _refreshVideo();
      if (mounted) setState(() => _busyRole = null);
    }
  }

  Future<void> _showFailureReports() async {
    List<dynamic> reports;
    var loadFailed = false;
    try {
      reports =
          await _channel.invokeListMethod<dynamic>('recentFailureReports') ??
          [];
    } on PlatformException {
      reports = [];
      loadFailed = true;
    } on MissingPluginException {
      if (mounted) {
        setState(() => _message = 'Failure report history is unavailable.');
      }
      return;
    }
    if (!mounted) return;
    await showModalBottomSheet<void>(
      context: context,
      useSafeArea: true,
      isScrollControlled: true,
      builder: (sheetContext) => StatefulBuilder(
        builder: (sheetContext, update) => SizedBox(
          height: MediaQuery.sizeOf(sheetContext).height * 0.7,
          child: Column(
            children: [
              ListTile(
                title: const Text('Recent V2 failure reports'),
                subtitle: const Text(
                  'Private on this device · up to 20 reports',
                ),
                trailing: reports.isEmpty && !loadFailed
                    ? null
                    : TextButton(
                        onPressed: () async {
                          final clear = await showDialog<bool>(
                            context: sheetContext,
                            builder: (dialogContext) => AlertDialog(
                              title: const Text('Clear failure reports?'),
                              content: const Text(
                                'This removes only the private failure report history, not gallery videos.',
                              ),
                              actions: [
                                TextButton(
                                  onPressed: () =>
                                      Navigator.pop(dialogContext, false),
                                  child: const Text('Cancel'),
                                ),
                                TextButton(
                                  onPressed: () =>
                                      Navigator.pop(dialogContext, true),
                                  child: const Text('Clear'),
                                ),
                              ],
                            ),
                          );
                          if (clear != true || !sheetContext.mounted) return;
                          try {
                            await _channel.invokeMethod<void>(
                              'clearFailureReports',
                            );
                            if (sheetContext.mounted) {
                              update(() {
                                reports = [];
                                loadFailed = false;
                              });
                            }
                          } on PlatformException catch (e) {
                            if (mounted) {
                              setState(
                                () => _message =
                                    e.message ??
                                    'Could not clear failure reports.',
                              );
                            }
                          } on MissingPluginException {
                            if (mounted) {
                              setState(
                                () => _message =
                                    'Failure report history is unavailable.',
                              );
                            }
                          }
                        },
                        child: const Text('Clear'),
                      ),
              ),
              Expanded(
                child: reports.isEmpty
                    ? Center(
                        child: Text(
                          loadFailed
                              ? 'Could not read history. You can clear it; gallery videos are unaffected.'
                              : 'No saved failure reports.',
                        ),
                      )
                    : ListView.builder(
                        itemCount: reports.length,
                        itemBuilder: (context, index) {
                          final entry = reports[index];
                          final report = entry is Map ? entry['report'] : null;
                          final data = report is Map
                              ? report['v2Report']
                              : null;
                          if (report is! Map || data is! Map) {
                            return const SizedBox.shrink();
                          }
                          final time = entry is Map
                              ? entry['timestampMs']
                              : null;
                          final when =
                              time is num && time >= 0 && time < 253402300800000
                              ? DateTime.fromMillisecondsSinceEpoch(
                                  time.toInt(),
                                ).toLocal().toString().substring(0, 16)
                              : 'Time unavailable';
                          return ListTile(
                            title: Text(
                              data['Status']?.toString() ?? 'Unknown status',
                            ),
                            subtitle: Text(
                              '$when · ${data['Frames processed'] ?? 0} frames',
                            ),
                            trailing: const Icon(Icons.chevron_right),
                            onTap: () {
                              Navigator.pop(sheetContext);
                              if (mounted) {
                                ResultDetailsSheet.show(
                                  this.context,
                                  title: 'V2 failure report',
                                  subtitle: '',
                                  type: 'video',
                                  meta: Map<String, dynamic>.from(report),
                                );
                              }
                            },
                          );
                        },
                      ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Future<void> _loadState() async {
    final revision = _revision;
    try {
      final state = await _channel.invokeMapMethod<dynamic, dynamic>('state');
      if (mounted && state != null && _revision == revision) {
        setState(() => _state = state);
      }
    } on PlatformException {
      // The app remains usable even if this experimental channel is unavailable.
    } on MissingPluginException {
      // For unsupported platforms and widget tests.
    }
  }

  Future<void> _pickSources() async {
    if (_busyRole != null) return;
    _revision++;
    setState(() {
      _busyRole = 'sourcePicker';
      _message = null;
    });
    try {
      final result = await _channel.invokeMapMethod<dynamic, dynamic>(
        'pickSources',
      );
      if (!mounted || result == null) return;
      setState(() {
        if (result['state'] is Map) {
          _evictPreviews();
          _state = result['state'] as Map<dynamic, dynamic>;
        }
        final added = (result['added'] as num?)?.toInt() ?? 0;
        final failed = (result['failed'] as num?)?.toInt() ?? 0;
        if (added > 0) _clearRenderPreview();
        if (result['cancelled'] != true) {
          _message =
              '$added source photo${added == 1 ? '' : 's'} added${failed > 0 ? '; $failed could not be used' : ''}${result['truncated'] == true ? '. Only the first 32 were considered; add the rest in another batch' : ''}.';
        }
      });
    } on PlatformException catch (e) {
      if (mounted) {
        setState(
          () => _message = e.message ?? 'Could not select source photos.',
        );
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() => _message = 'Multiple-photo selection is unavailable.');
      }
    } finally {
      await _refreshVideo();
      if (mounted) setState(() => _busyRole = null);
    }
  }

  Future<void> _pick(String role) async {
    if (_busyRole != null) return;
    _revision++;
    setState(() {
      _busyRole = role;
      _message = null;
    });
    try {
      final result = await _channel.invokeMapMethod<dynamic, dynamic>(
        'pickImage',
        {'role': role},
      );
      if (!mounted || result == null) return;
      setState(() {
        if (result['state'] is Map) {
          _evictPreviews();
          _clearRenderPreview();
          _state = result['state'] as Map<dynamic, dynamic>;
        }
        if (result['error'] != null) _message = result['error'].toString();
      });
    } on PlatformException catch (e) {
      if (mounted) {
        setState(
          () => _message = e.message ?? 'Could not open V2 image selection.',
        );
      }
    } on MissingPluginException {
      if (mounted) {
        setState(
          () =>
              _message = 'V2 image selection is not available on this device.',
        );
      }
    } finally {
      await _refreshVideo();
      if (mounted) setState(() => _busyRole = null);
    }
  }

  Future<void> _render() async {
    if (_busyRole != null) return;
    _revision++;
    final clock = Stopwatch()..start();
    setState(() {
      _busyRole = 'render';
      _message = null;
      _clearRenderPreview();
    });
    try {
      final result = await _channel.invokeMapMethod<dynamic, dynamic>(
        'renderPreview',
        {'modelThreads': _modelThreads, 'eyeGuard': _eyeGuard},
      );
      if (!mounted) return;
      final bytes = result?['preview'];
      if (bytes is! Uint8List) {
        throw const FormatException('No preview returned');
      }
      final width = result?['width'];
      final height = result?['height'];
      setState(() {
        _renderPreview = bytes;
        _renderInfo =
            'Full-resolution result: $width × $height. Button to preview: ${(clock.elapsedMilliseconds / 1000).toStringAsFixed(1)} s.';
      });
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => _message = e.message ?? 'V2 could not render.');
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() => _message = 'V2 rendering is unavailable in this build.');
      }
    } on FormatException {
      if (mounted) {
        setState(() => _message = 'V2 did not return a valid preview.');
      }
    } finally {
      if (mounted) setState(() => _busyRole = null);
    }
  }

  Future<void> _inspectPhotoStages() async {
    if (_busyRole != null) return;
    setState(() {
      _busyRole = 'inspect';
      _message = null;
    });
    Map<dynamic, dynamic>? response;
    // `_busyRole` gates every render/save/pick button on this screen. It used to be cleared
    // in a `finally` that ran only *after* the stage dialog was dismissed, so any path that
    // unwound out of the dialog while it was open skipped the clear and left the whole tab
    // greyed out until the app was restarted. The role is now released before anything is
    // shown to the user; the dialog cannot hold the tab hostage.
    try {
      response = await _channel.invokeMapMethod<dynamic, dynamic>(
        'inspectPhotoStages',
        {'modelThreads': _modelThreads},
      );
      if (!mounted) return;
      const stages = <String, String>{
        'original': 'Original target',
        'aligned': 'Aligned target crop',
        'model': 'Model output (already mixed with target)',
        'rawMask': 'Raw model mask',
        'alpha': 'Processed blend alpha',
        'composite': 'Final composite',
      };
      if (response == null ||
          stages.keys.any((k) => response![k] is! Uint8List)) {
        throw const FormatException('Missing diagnostic stage');
      }
      final frames = response;
      // Free the tab first, then show the images.
      setState(() => _busyRole = null);
      await showDialog<void>(
        context: context,
        builder: (context) => AlertDialog(
          title: const Text('Photo stage inspector'),
          content: SizedBox(
            width: 440,
            child: SingleChildScrollView(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                mainAxisSize: MainAxisSize.min,
                children: [
                  const Text(
                    'Same target, smaller. The model output is already mixed in. In the alpha, white means more swap.',
                  ),
                  const SizedBox(height: 12),
                  for (final entry in stages.entries) ...[
                    Text(
                      entry.value,
                      style: const TextStyle(fontWeight: FontWeight.bold),
                    ),
                    const SizedBox(height: 4),
                    Image.memory(
                      frames[entry.key] as Uint8List,
                      height: 190,
                      fit: BoxFit.contain,
                    ),
                    const SizedBox(height: 12),
                  ],
                ],
              ),
            ),
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context),
              child: const Text('Close'),
            ),
          ],
        ),
      );
      return;
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => _message = e.message ?? 'Could not inspect this photo.');
      }
    } on MissingPluginException {
      if (mounted) setState(() => _message = 'Photo inspection is unavailable.');
    } on FormatException {
      if (mounted) {
        setState(() => _message = 'Photo inspection returned incomplete stages.');
      }
    } finally {
      if (response != null) {
        for (final value in response.values) {
          if (value is Uint8List) {
            await MemoryImage(value).evict();
            value.fillRange(0, value.length, 0);
          }
        }
      }
      // Belt and braces: whatever happened above, the tab must never be left busy.
      if (mounted && _busyRole == 'inspect') {
        setState(() => _busyRole = null);
      }
    }
  }

  Future<void> _savePhoto() async {
    if (_busyRole != null || _renderPreview == null) return;
    setState(() {
      _busyRole = 'save';
      _message = null;
    });
    try {
      await _channel.invokeMapMethod<dynamic, dynamic>('savePhoto');
      if (mounted) {
        setState(
          () => _message = 'Saved full-resolution PNG to Pictures/TurboSwap. It is visible to gallery apps.',
        );
      }
    } on PlatformException catch (e) {
      if (mounted) {
        setState(() => _message = e.message ?? 'Could not save the V2 photo.');
      }
    } on MissingPluginException {
      if (mounted) {
        setState(
          () => _message = 'V2 photo saving is unavailable in this build.',
        );
      }
    } finally {
      if (mounted) setState(() => _busyRole = null);
    }
  }

  Future<void> _clear(String role) async {
    if (_busyRole != null) return;
    _revision++;
    setState(() {
      _busyRole = role;
      _message = null;
      _clearRenderPreview();
    });
    try {
      final state = await _channel.invokeMapMethod<dynamic, dynamic>('clear', {
        'role': role,
      });
      if (mounted && state != null) {
        _evictPreviews();
        setState(() => _state = state);
      }
    } on PlatformException catch (e) {
      if (mounted) {
        setState(
          () => _message = e.message ?? 'Could not clear this V2 photo.',
        );
      }
    } on MissingPluginException {
      if (mounted) {
        setState(
          () =>
              _message = 'V2 image selection is not available on this device.',
        );
      }
    } finally {
      await _refreshVideo();
      if (mounted) setState(() => _busyRole = null);
    }
  }

  Future<void> _sourcesSheet() async {
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (sheetContext) => StatefulBuilder(
        builder: (sheetContext, update) => SafeArea(
          child: ConstrainedBox(
            constraints: BoxConstraints(
              maxHeight: MediaQuery.sizeOf(sheetContext).height * .8,
            ),
            child: ListView(
              shrinkWrap: true,
              padding: const EdgeInsets.fromLTRB(20, 0, 20, 20),
              children: [
                Text(
                  'Source photos',
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                const Text(
                  'Choose photos of the same consenting person. Fusion is experimental; identity is not verified.',
                ),
                TextButton.icon(
                  onPressed: _busyRole == null
                      ? () async {
                          await _pickSources();
                          if (sheetContext.mounted) update(() {});
                        }
                      : null,
                  icon: const Icon(Icons.add_photo_alternate_outlined),
                  label: const Text('Add multiple photos'),
                ),
                const Text(
                  'Up to 32 photos per selection. You can add more in another batch.',
                ),
                // Clearing lives next to the thing it clears. A reset in a distant menu is the
                // reason this was annoying in the first place: you had to go somewhere else to
                // undo something that was in front of you.
                Align(
                  alignment: Alignment.centerLeft,
                  child: TextButton.icon(
                    onPressed: _busyRole == null
                        ? () async {
                            // Close the sheet first: the confirm dialog must not open on top of
                            // a sheet that is still animating.
                            Navigator.pop(sheetContext);
                            await _resetV2Photos();
                          }
                        : null,
                    icon: const Icon(Icons.delete_sweep_outlined, size: 18),
                    label: const Text('Clear all photos'),
                  ),
                ),
                for (final role in [..._sourceRoles, _nextSourceRole])
                  Builder(
                    builder: (context) {
                      final slot = _state[role] is Map
                          ? _state[role] as Map
                          : null;
                      final bytes = slot?['thumbnail'];
                      final label = role == 'source'
                          ? 'Photo 1'
                          : 'Photo ${role.substring(6)}';
                      return ListTile(
                        contentPadding: EdgeInsets.zero,
                        leading: bytes is Uint8List
                            ? ClipRRect(
                                borderRadius: BorderRadius.circular(6),
                                child: Image.memory(
                                  bytes,
                                  width: 45,
                                  height: 45,
                                  fit: BoxFit.cover,
                                ),
                              )
                            : const Icon(Icons.person_outline),
                        title: Text(label),
                        subtitle: Text(
                          slot == null ? 'Not selected' : 'Face detected',
                        ),
                        onTap: _busyRole == null
                            ? () async {
                                await _pick(role);
                                if (sheetContext.mounted) update(() {});
                              }
                            : null,
                        trailing: slot == null
                            ? const Icon(Icons.add)
                            : IconButton(
                                tooltip: 'Clear $label',
                                icon: const Icon(Icons.close),
                                onPressed: _busyRole == null
                                    ? () async {
                                        await _clear(role);
                                        if (sheetContext.mounted) update(() {});
                                      }
                                    : null,
                              ),
                      );
                    },
                  ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Future<void> _settingsSheet() async {
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (sheetContext) => StatefulBuilder(
        builder: (sheetContext, update) => SafeArea(
          child: ConstrainedBox(
            constraints: BoxConstraints(
              maxHeight: MediaQuery.sizeOf(sheetContext).height * .8,
            ),
            child: ListView(
              shrinkWrap: true,
              padding: const EdgeInsets.fromLTRB(20, 0, 20, 20),
              children: [
                Text(
                  'V2 settings',
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                const SizedBox(height: 8),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Live side-by-side preview'),
                  subtitle: const Text(
                    'Matched frames during render. Slower; quality unchanged.',
                  ),
                  value: _livePreview,
                  onChanged: _busyRole == null
                      ? (v) {
                          setState(() => _livePreview = v);
                          update(() {});
                        }
                      : null,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Lock first face'),
                  subtitle: Text(
                    _lockFirstFace && !_allowReacquire
                        ? 'Lock is on with reacquire off. If the lock drops, the rest of '
                          'the clip is skipped. Turn on reacquire below.'
                        : 'Experimental. Can lose or switch the person.',
                    style: TextStyle(
                      fontSize: 11.5,
                      color: _lockFirstFace && !_allowReacquire
                          ? Theme.of(context).colorScheme.error
                          : null,
                    ),
                  ),
                  value: _lockFirstFace,
                  onChanged: _busyRole == null
                      ? (v) {
                          setState(() => _lockFirstFace = v);
                          update(() {});
                        }
                      : null,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Smooth face landmarks'),
                  subtitle: const Text(
                    'Experimental. Reduces jitter; may lag or misalign.',
                  ),
                  value: _smoothLandmarks,
                  onChanged: _busyRole == null
                      ? (v) {
                          setState(() => _smoothLandmarks = v);
                          update(() {});
                        }
                      : null,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Turned-angle tracking'),
                  subtitle: const Text(
                    'Keeps swapping when the head turns until only one side of the face is '
                    'visible, by carrying the hidden points from the last clear frame. Single '
                    'face only, and it stops rather than guessing once the face moves too fast.',
                  ),
                  value: !_lockFirstFace && _recoverPartialLandmarks,
                  onChanged: _busyRole == null && !_lockFirstFace
                      ? (v) {
                          setState(() => _recoverPartialLandmarks = v);
                          update(() {});
                        }
                      : null,
                ),
                if (_lockFirstFace)
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Try face reacquisition'),
                    subtitle: const Text(
                      'Experimental. May pick the wrong person after tracking is lost.',
                    ),
                    value: _allowReacquire,
                    onChanged: _busyRole == null
                        ? (v) {
                            setState(() => _allowReacquire = v);
                            update(() {});
                          }
                        : null,
                  ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Fast face detection'),
                  subtitle: const Text(
                    'On by default for speed. Detects every frame; turn off if a face is missed.',
                  ),
                  value: _fastDetector,
                  onChanged: _busyRole == null
                      ? (v) {
                          setState(() => _fastDetector = v);
                          update(() {});
                        }
                      : null,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Smaller detector input'),
                  subtitle: const Text(
                    'On by default. Detects at up to 480 px; your output size and frame rate are unchanged.',
                  ),
                  value: _smallDetectorInput,
                  onChanged: _busyRole == null
                      ? (v) {
                          setState(() => _smallDetectorInput = v);
                          update(() {});
                        }
                      : null,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Try foreground protection'),
                  subtitle: const Text(
                    'Holds objects in front of the face. Needs its Models Hub model; may flicker.',
                  ),
                  value: _protectForeground,
                  onChanged:
                      _busyRole == null &&
                          _modelStatus['protectionPresent'] == true
                      ? (v) {
                          setState(() {
                            _protectForeground = v;
                            if (v) _wideTargetMouth = false;
                          });
                          update(() {});
                        }
                      : null,
                ),
                if (_modelStatus['protectionPresent'] != true)
                  TextButton.icon(
                    onPressed: widget.onOpenModelsHub == null
                        ? null
                        : () {
                            Navigator.pop(sheetContext);
                            widget.onOpenModelsHub!();
                          },
                    icon: const Icon(Icons.hub_outlined),
                    label: const Text('Get foreground model in Models Hub'),
                  ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Preserve model mask gaps'),
                  subtitle: const Text(
                    'Experimental. Keeps gaps the model predicts; may flicker.',
                  ),
                  value: _preserveMaskGaps,
                  onChanged: _busyRole == null
                      ? (v) {
                          setState(() => _preserveMaskGaps = v);
                          update(() {});
                        }
                      : null,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Keep target mouth'),
                  subtitle: const Text(
                    'Experimental. Keeps the target mouth, not the source mouth.',
                  ),
                  value: _preserveTargetMouth,
                  onChanged: _busyRole == null
                      ? (v) {
                          setState(() => _preserveTargetMouth = v);
                          update(() {});
                        }
                      : null,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Wider target mouth area'),
                  subtitle: const Text(
                    'Experimental. Keeps more of the target lower face; may seam.',
                  ),
                  value: _wideTargetMouth,
                  onChanged:
                      _busyRole == null &&
                          _preserveTargetMouth &&
                          !_protectForeground
                      ? (v) {
                          setState(() => _wideTargetMouth = v);
                          update(() {});
                        }
                      : null,
                ),
                const Padding(
                  padding: EdgeInsets.only(top: 16),
                  child: Text('Mask crop',
                      style: TextStyle(fontWeight: FontWeight.w600)),
                ),
                const Text(
                  'Trims the swap at each face edge. Lower the bottom slider to keep the mouth and chin.',
                  style: TextStyle(fontSize: 12),
                ),
                _cropSlider('Top', _cropTop, (v) => setState(() => _cropTop = v)),
                _cropSlider('Bottom', _cropBottom, (v) => setState(() => _cropBottom = v)),
                _cropSlider('Left', _cropLeft, (v) => setState(() => _cropLeft = v)),
                _cropSlider('Right', _cropRight, (v) => setState(() => _cropRight = v)),
                if (_cropTop + _cropBottom + _cropLeft + _cropRight > 0)
                  TextButton(
                    onPressed: _busyRole != null
                        ? null
                        : () {
                            setState(() {
                              _cropTop = 0;
                              _cropBottom = 0;
                              _cropLeft = 0;
                              _cropRight = 0;
                            });
                            update(() {});
                          },
                    child: const Text('Reset mask crop'),
                  ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Save blend-dump images'),
                  subtitle: const Text(
                    'Diagnostic. The next render saves its mask, final alpha and the before/after '
                    'frame as PNGs so a blending problem can be looked at instead of guessed.',
                  ),
                  value: _blendDump,
                  onChanged: _busyRole == null
                      ? (v) async {
                          setState(() => _blendDump = v);
                          await _channel.invokeMethod('setBlendDump', {'enabled': v});
                        }
                      : null,
                ),
                if (_blendDump)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: Row(
                      children: [
                        OutlinedButton.icon(
                          onPressed: () async {
                            try {
                              final r = await _channel.invokeMethod('exportBlendDump');
                              final n = (r as Map?)?['files'];
                              if (!mounted) return;
                              ScaffoldMessenger.of(context).showSnackBar(SnackBar(
                                content: Text('Copied $n images to Downloads/TurboSwapBlendDump'),
                              ));
                            } catch (e) {
                              if (!mounted) return;
                              ScaffoldMessenger.of(context).showSnackBar(SnackBar(
                                content: Text('$e'.replaceFirst('PlatformException(', '').split(',').first),
                              ));
                            }
                          },
                          icon: const Icon(Icons.download_rounded, size: 17),
                          label: const Text('Export dump images'),
                        ),
                      ],
                    ),
                  ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Record performance snapshots'),
                  subtitle: const Text(
                    'Adds memory and thermal readings to the private report. Adds overhead.',
                  ),
                  value: _measurePerformance,
                  onChanged: _busyRole == null
                      ? (v) {
                          setState(() => _measurePerformance = v);
                          update(() {});
                        }
                      : null,
                ),
                SwitchListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Release source models during video'),
                  subtitle: const Text(
                    'Experimental. Frees source sessions after preparation; loading peak unchanged.',
                  ),
                  value: _releaseVideoPreparation,
                  onChanged: _busyRole == null
                      ? (v) {
                          setState(() => _releaseVideoPreparation = v);
                          update(() {});
                        }
                      : null,
                ),
                ListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('Model CPU threads'),
                  subtitle: const Text(
                    'Photo and video models, not face detection. More threads may run hotter or slower.',
                  ),
                  trailing: DropdownButton<int>(
                    value: _modelThreads,
                    items: [
                      for (final n in [1, 2, 3, 4, 5, 6, 7, 8])
                        DropdownMenuItem(value: n, child: Text('$n')),
                    ],
                    onChanged: _busyRole == null
                        ? (n) {
                            if (n != null) {
                              setState(() => _modelThreads = n);
                              update(() {});
                            }
                          }
                        : null,
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Map<String, dynamic>? _lastTimings() {
    final t = _video['timingsMs'];
    return t is Map ? Map<String, dynamic>.from(t) : null;
  }

  /// Where the render time went, ranked, so the question "what should I change" answers
  /// itself. Previously the user read a wall time and then had to guess which stage it was in.
  String _stageSplitLine() {
    final t = _lastTimings();
    if (t == null) return '';
    final parts = <MapEntry<String, int>>[];
    void take(String key, String label) {
      final v = t[key];
      if (v is num && v > 0) parts.add(MapEntry(label, v.toInt()));
    }
    take('decodeOther', 'decode');
    take('detection', 'detection');
    take('composite', 'blend');
    take('inference', 'model');
    take('yuvConversion', 'pixel conversion');
    take('encode', 'encode');
    if (parts.isEmpty) return '';
    parts.sort((a, b) => b.value.compareTo(a.value));
    final top = parts.take(3).map((e) => '${e.key} ${(e.value / 1000).toStringAsFixed(1)}s');
    // Build 117: say what these numbers actually are. "model 11.0s" over 434 frames of 224x224
    // inference is not model time - it is dominated by per-call session overhead, and reading it
    // as model cost sends the next fix in the wrong direction. Label it, and name the real levers.
    return 'Most of the time went to: ${top.join(' · ')}. '
        'Model time here includes per-frame ONNX session overhead, not just inference. '
        'Detection, decode and pixel conversion are the honest levers.';
  }

  int _framesDone() {
    final p = _video['progress'];
    final live = p is Map ? (p['frames'] as num?)?.toInt() : null;
    return live ?? (_video['frames'] as num?)?.toInt() ?? 0;
  }

  int _framesTotal() {
    final p = _video['progress'];
    final live = p is Map ? (p['totalFrames'] as num?)?.toInt() : null;
    return live ?? (_video['totalFrames'] as num?)?.toInt() ?? 0;
  }

  /// Estimated total render time.
  ///
  /// Deliberately returns null until enough frames have been measured to extrapolate: an
  /// estimate from one frame is a guess wearing a number's clothes, and a wrong estimate that
  /// keeps jumping is worse than no estimate.
  Duration? _estimateTotal() {
    final elapsedMs = (_video['progress'] is Map)
        ? (_video['progress'] as Map)['elapsedMs'] as num?
        : null;
    final done = _framesDone();
    final total = _framesTotal();
    if (elapsedMs == null || done < 5 || total <= 0) return null;
    final perFrame = elapsedMs.toDouble() / done;
    return Duration(milliseconds: (perFrame * total).round());
  }

  /// Trim window for long clips.
  ///
  /// Same control as the Video tab, so the two tabs stop teaching different gestures for the
  /// same job. V2 stores a start and a length (the engine's clip limiter is duration-based);
  /// TrimBar speaks start and end, so conversion happens here and nowhere else.
  Widget _trimCard(ColorScheme cs) {
    final totalMs = (_video['durationMs'] is num)
        ? (_video['durationMs'] as num).toInt()
        : ((_video['durationUs'] is num)
              ? ((_video['durationUs'] as num).toInt() ~/ 1000)
              : 0);
    if (totalMs <= 0) return const SizedBox.shrink();
    final start = _trimStartMs.clamp(0, (totalMs - TrimBar.minLengthMs).clamp(0, totalMs));
    final end = _trimLengthMs == 0
        ? totalMs
        : (start + _trimLengthMs).clamp(start + TrimBar.minLengthMs, totalMs);
    return Card(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(14, 12, 14, 12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // Header row: the trim state as a fact on the left, the way out on the right,
            // matching the reference layout. Before this the card had no header, so nothing
            // told you whether the next render would use the whole clip or a window.
            Row(
              children: [
                Icon(Icons.content_cut_rounded, size: 17, color: cs.primary),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    _trimLengthMs == 0
                        ? 'Whole clip · ${TrimBar.clock(totalMs)}'
                        : 'Trimmed · ${TrimBar.clock(end - start)}',
                    style: const TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                ),
                TextButton(
                  onPressed: _busyRole == null
                      ? () => setState(() {
                            _trimStartMs = 0;
                            _trimLengthMs = 0;
                          })
                      : null,
                  child: const Text('Reset'),
                ),
              ],
            ),
            // Placement note. The filmstrip used to sit under the slider, which split the
            // gesture from its feedback: you dragged one thing and watched another, lower
            // down the screen. The frame now sits between the bar and the numbers, so the
            // three things that describe one decision (handles, frame, clock) read top to
            // bottom as a single unit. This is why the preview also refreshes on import and on
            // handle release rather than on every pixel of travel.
            TrimBar(
              durationMs: totalMs,
              startMs: start,
              endMs: end,
              enabled: _busyRole == null,
              onChanged: (v) => setState(() {
                _trimStartMs = v.start;
                // A whole-clip selection stays as length 0, so the engine is left on its
                // default path and a user who never trims gets exactly the old behaviour.
                _trimLengthMs = (v.start == 0 && v.end >= totalMs - TrimBar.minLengthMs ~/ 2)
                    ? 0
                    : v.end - v.start;
              }),
              onChangeEnd: _busyRole == null ? () => setState(() {}) : null,
            ),
            // Build 114. The 120 px trim-scrub preview and its "Frame at 00:00" label lived
            // here. The owner's report: "too big ... it's useless and space consuming" - and it
            // was worse than useless, because the frame it fetched was a separate decode that
            // never advanced during a render. Removed rather than shrunk, so the Trim panel is
            // the handles and the clip's real length and nothing else.
            //
            // What stays: the handles themselves, because they decide what gets rendered. Only
            // the frozen picture of the result went.
            const SizedBox(height: 4),
            Text(
              _trimLengthMs == 0
                  ? 'Whole clip will render.'
                  : 'Only the selected window will render.',
              style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant),
            ),
          ],
        ),
      ),
    );
  }

  String _seconds(dynamic ms) =>
      '${(((ms as num?) ?? 0) / 1000).toStringAsFixed(1)}s';

  Widget _liveComparison() {
    final data = _video['livePreview'];
    final live = data is Map ? data : const {};
    final preview = _frozenPreview ?? live;
    final before = preview['original'];
    final after = preview['processed'];
    // _busyRole == 'video' already means a job is running, so live frames must be offered even
    // if the stored toggle reads false; the tests and the tab both reach this state.
    final offered = _livePreview || _busyRole == 'video';
    if (!offered || before is! Uint8List || after is! Uint8List) {
      return SizedBox.expand(
        child: ColoredBox(
          color: Colors.black,
          child: Center(
            child: Text(
              offered
                  ? 'Waiting for live frames…'
                  : 'Live preview disabled',
              style: const TextStyle(color: Colors.white),
            ),
          ),
        ),
      );
    }
    Widget side(String label, Uint8List bytes) => Expanded(
      child: Column(
        children: [
          Text(label, style: const TextStyle(color: Colors.white)),
          // Build 114. No InteractiveViewer: zoom and pan are not allowed on these tabs, and
          // once the Freeze button was the only thing that enabled panning, the wrapper was
          // just a disabled gesture layer around an image.
          Expanded(
            child: Image.memory(
              bytes,
              fit: BoxFit.contain,
              gaplessPlayback: true,
            ),
          ),
        ],
      ),
    );
    final age = ((preview['ageMs'] as num?) ?? 0) / 1000;
    final result = preview['swapped'] == true ? 'Swapped' : 'Unchanged';
    // Build 114. Two things were taken out of here, both of them the owner's report.
    //
    // 1. The Compare / Original only / Processed only pills and the Freeze button. They added
    //    three stacked rows above the picture inside a box that was capped at 260 px, so on a
    //    completed render the column overflowed and painted over the status text underneath -
    //    the "text overlapping ... forbids pressing play" bug. Zoom and pan are also explicitly
    //    not allowed on these tabs, so Freeze (whose only purpose was to hold a frame still so
    //    you could pinch it) goes with them.
    // 2. The layout is now strictly picture-then-caption, so its height is bounded by the box.
    return SizedBox.expand(
      child: ColoredBox(
        color: Colors.black,
        child: Column(
          children: [
            Expanded(
              child: Row(
                children: [side('Original', before), side('Processed', after)],
              ),
            ),
            Padding(
              padding: const EdgeInsets.fromLTRB(6, 2, 6, 4),
              child: Text(
                'Frame ${preview['frame']} · $result · sampled about once per second, not playback · ${age.toStringAsFixed(1)}s old · no audio',
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: const TextStyle(color: Colors.white, fontSize: 10.5),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _progressPanel(ColorScheme cs) {
    final progress = _video['progress'] is Map
        ? _video['progress'] as Map
        : const {};
    final live = progress['timingsMs'] is Map
        ? progress['timingsMs'] as Map
        : const {};
    final finished = _video['timingsMs'] is Map
        ? _video['timingsMs'] as Map
        : const {};
    final times = _busyRole == 'video' ? live : finished;
    final frames =
        (progress['frames'] as num?)?.toInt() ??
        (_video['frames'] as num?)?.toInt() ??
        0;
    final swapped =
        (progress['swapped'] as num?)?.toInt() ??
        (_video['swapped'] as num?)?.toInt() ??
        0;
    final elapsed = (progress['elapsedMs'] as num?)?.toDouble() ?? 0;
    final running = _busyRole == 'video';
    final report = _video['report'];
    final reportDetails = report is Map ? report['v2Report'] : null;
    final reportStatus = reportDetails is Map ? reportDetails['Status'] : null;
    final phase = _cancellingVideo && running
        ? 'Cancelling…'
        : progress['phase'] == 'saving'
        ? 'Saving to App Gallery'
        : running
        ? 'Rendering'
        : _video['outputReady'] == true
        ? (reportStatus?.toString() ?? 'Finished')
        : (reportStatus?.toString() ?? 'Ready');
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(
                    phase,
                    style: const TextStyle(fontWeight: FontWeight.bold),
                  ),
                ),
                if (running)
                  Text(
                    'Ways out are pinned above the preview.',
                    style: TextStyle(fontSize: 11.4, color: cs.onSurfaceVariant),
                  ),
              ],
            ),
            if (running)
              LinearProgressIndicator(
                value: (progress['fraction'] as num?)?.toDouble().clamp(0, 1),
              ),
            // Build 114. `elapsed` was computed here and never printed - the analyzer had been
            // flagging it. The Status panel is the place a finished job's own timeline belongs,
            // so it is shown rather than deleted.
            if (elapsed > 0)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Text(
                  'Engine time: ${(elapsed / 1000).toStringAsFixed(1)} s',
                  style: TextStyle(fontSize: 11.6, color: cs.onSurfaceVariant),
                ),
              ),
            // Render time used to be repeated here. It is owned by the summary line directly
            // above the preview now that the panel and that summary share one column - showing
            // it twice was only invisible while they lived on separate pages.
            if (_cancellingVideo && running)
              const Text(
                'Waiting for the current step to stop. A save already in progress may still appear.',
                style: TextStyle(fontSize: 11),
              ),
            // The one-line summary is pinned under the picture so it is visible from every
            // section; repeating it here would show it twice. Coverage and the breakdown stay.
            if (frames > 0 && swapped < frames)
              Text(
                '${frames - swapped} frames were not swapped. Detection, tracking or processing may be the cause.',
                style: TextStyle(color: cs.error, fontSize: 11),
              ),
            if (frames > 0)
              Text(
                'Swap coverage ${(100 * swapped / frames).toStringAsFixed(1)}% of processed frames',
                style: const TextStyle(fontSize: 11),
              ),
            if (running && progress['fraction'] is num)
              Text(
                'Video position ${(100 * ((progress['fraction'] as num).toDouble().clamp(0, 1))).toStringAsFixed(0)}% (approximate)',
                style: const TextStyle(fontSize: 11),
              ),
            if (times.isNotEmpty) ...[
              const SizedBox(height: 4),
              Text(
                'Detection ${_seconds(times['detect'])} · Processing ${_seconds(times['process'])} · Encoding ${_seconds(times['encode'])}',
                style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
              ),
              Text(
                'Inside processing: Align ${_seconds(times['alignment'])} · Model ${_seconds(times['inference'])} · Blend ${_seconds(times['composite'])}',
                style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
              ),
              Text(
                'Setup ${_seconds(times['setup'])} · Pixel conversion ${_seconds(times['yuvConversion'])}${times.containsKey('decodeOther') ? ' · Decode/other ${_seconds(times['decodeOther'])}' : ''}${times.containsKey('finish') ? ' · Finish/audio ${_seconds(times['finish'])}' : ''}',
                style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
              ),
            ],
            if (progress['trackingLost'] == true ||
                _video['trackingLost'] == true)
              Text(
                (running
                        ? _renderAllowReacquire
                        : (reportDetails is Map &&
                              (reportDetails['Lock behavior']
                                      ?.toString()
                                      .contains('reacquisition') ??
                                  false)))
                    ? 'Face lock lost. Reacquire may pick the wrong person. Check the output.'
                    : 'Face lock lost; later frames pass through unchanged.',
                style: TextStyle(color: cs.error, fontSize: 11),
              ),
            if (_video['report'] is Map && !running)
              TextButton.icon(
                onPressed: () => ResultDetailsSheet.show(
                  context,
                  title: 'V2 render report',
                  subtitle: '',
                  type: 'video',
                  meta: Map<String, dynamic>.from(_video['report'] as Map),
                ),
                icon: const Icon(Icons.receipt_long),
                label: const Text('Details / Copy report'),
              ),
            if (_video['failureReportPersisted'] == false && !running)
              Text(
                'Could not save this report. Copy it now.',
                style: TextStyle(color: cs.error, fontSize: 11),
              ),
          ],
        ),
      ),
    );
  }

  Future<void> _chooseV2FaceLock({bool add = false}) async {
    final choice = await showFaceLockPicker(
      context,
      source: 'v2',
      durationMs: _videoDurationMs(),
      initialMs: _trimStartMs,
    );
    if (choice == null || !mounted) return;
    setState(() {
      _addLock(choice, add: add);
      // A picked face needs the first-face lock path, so it is switched on with the pick.
      _lockFirstFace = true;
    });
  }

  Widget _v2FaceLockTile() {
    final cs = Theme.of(context).colorScheme;
    final locked = _lockKps != null && _lockFirstFace;
    final busy = _busyRole != null;
    final hasVideo = _videoDurationMs() > 0;
    // Picking a face only needs a loaded video and no render running. Unrelated busy states
    // (a photo picker, a status refresh) should not grey the button out.
    const renderRoles = {'render', 'video', 'save', 'videoSave', 'hardReset', 'resetVideo'};
    final rendering = renderRoles.contains(_busyRole);
    final canPick = hasVideo && !rendering;
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            locked
                ? _lockSummary()
                : 'Face lock off: the largest face is used',
            style: const TextStyle(fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 2),
          Text(
            'For a video with more than one person. Pick the person to keep; others are left untouched.',
            style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant),
          ),
          if (!canPick)
            Text(
              hasVideo
                  ? 'Wait until the current render finishes (${_busyRole ?? ''}).'
                  : 'Load a video first.',
              style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant),
            ),
          const SizedBox(height: 6),
          Row(
            children: [
              OutlinedButton(
                onPressed: canPick ? _chooseV2FaceLock : null,
                child: Text(locked ? 'Change face' : 'Choose face'),
              ),
              if (locked && _locks.length < 3)
                OutlinedButton(
                  onPressed: canPick ? () => _chooseV2FaceLock(add: true) : null,
                  child: const Text('Add face'),
                ),
              if (locked)
                TextButton(
                  onPressed: busy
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
    );
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final selected = _video['selected'] == true;
    final input = _video['inputUri'] as String?;
    final output = _video['outputPath'] as String?;
    final canRender =
        _busyRole == null &&
        _sourceRoles.isNotEmpty &&
        _modelStatus['installed'] == true &&
        selected;

    return SafeArea(
      child: Column(
        children: [
          _header(context),
          const SizedBox(height: 6),
          SegmentedButton<bool>(
            segments: const [
              ButtonSegment(
                value: false,
                icon: Icon(Icons.videocam_outlined),
                label: Text('Video'),
              ),
              ButtonSegment(
                value: true,
                icon: Icon(Icons.photo_outlined),
                label: Text('Photo'),
              ),
            ],
            selected: {_photoMode},
            onSelectionChanged: _busyRole == null
                ? (selection) => setState(() => _photoMode = selection.first)
                : null,
          ),
          const SizedBox(height: 8),
          // Pinned preview, then short named pages. The tab used to be a single ListView of
          // every control at once, which is why it felt bottomless.
          Expanded(
            child: _photoMode
                ? _photoBody(cs)
                : _videoBody(cs, input, output, selected, canRender),
          ),
        ],
      ),
    );
  }

  Widget _header(BuildContext context) {
    return Row(
      children: [
        Expanded(
          child: Padding(
            padding: const EdgeInsets.only(left: 4),
            child: Text('V2 Swap', style: Theme.of(context).textTheme.titleLarge),
          ),
        ),
        // Hard reset. Deliberately in the header rather than buried in settings: the whole
        // complaint was that clearing a bad session took more taps than making one. It
        // confirms first and never deletes anything from the device.
        IconButton(
          tooltip: 'Reset this tab',
          icon: const Icon(Icons.restart_alt),
          onPressed: _busyRole == null ? _hardResetV2 : null,
        ),
        IconButton(
          tooltip: 'Recent V2 failure reports',
          onPressed: _busyRole == null ? _showFailureReports : null,
          icon: const Icon(Icons.history),
        ),
        IconButton(
          tooltip: 'V2 settings',
          onPressed: _busyRole == null ? _settingsSheet : null,
          icon: const Icon(Icons.tune),
        ),
      ],
    );
  }

  /// The original V2 layout: picture at the top of one scrolling column, then the control cards,
  /// then the Render button. The pinned-preview page switcher from 1.1.0.28 is gone, reverted at
  /// the owner's request. The section builders survive as card groups; they no longer own a
  /// ListView each.
  Widget _videoBody(ColorScheme cs, String? input, String? output, bool selected, bool canRender) {
    // Build 114. This was a ListView. It now holds a pinned preview plus a section panel that
    // fills the rest of the screen, and `Expanded`/`IndexedStack` are not legal inside a scroll
    // view - the layout threw "Incorrect use of ParentDataWidget" the first time it was run.
    // Each section panel scrolls internally, so nothing is lost by dropping the outer scroll.
    return Padding(
      padding: const EdgeInsets.fromLTRB(12, 4, 12, 8),
      child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // Build 114. One preview, full width, sized by the clip's own shape and capped at 38% of
        // the viewport so a portrait 720x1280 clip cannot swallow the screen. The old
        // `maxWidth: 300, maxHeight: 260` box is what let the completed-state column (mode pills
        // + Freeze + two panes) paint outside its own bounds and over the status text - the
        // "text overlapping the preview" report. Those pills are gone from the live comparison
        // (see _liveComparison), and the box is now allowed to be as wide as the screen.
        // Build 122: the box is now a fixed share of the screen and the player fills it (see
        // V2VideoPlayer). Its picture, chips, transport bar and caption all sit inside, so the
        // caption can no longer fall under the clip edge the way it did at 38%.
        // Build 124: the picture is 30% of the screen (see _videoPreviewBox).
        _videoPreviewBox(input, output, selected),
        const SizedBox(height: 6),
        // The pinned summary sits directly under the picture, on its own opaque surface.
        _withMessage(cs, const SizedBox.shrink()),
        const SizedBox(height: 4),
        // Render | Faces | Quality | Trim | Status. Tap-only, every panel kept alive, so a
        // section change never disposes a native video surface.
        Expanded(
          child: SectionPanels(
            titles: const ['Render', 'Faces', 'Quality', 'Trim', 'Status'],
            panels: [
              Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  _renderSection(cs, canRender, selected),
                  const SizedBox(height: 10),
                  _renderFooter(canRender),
                ],
              ),
              _sourceSection(cs),
              _qualitySection(cs),
              _trimSection(cs, selected),
              // Status used to be conditional; an empty panel is worse than a "nothing yet"
              // line, so the panel always exists and says what it has.
              _v2ShowProgress
                  ? _progressSection(cs)
                  : Padding(
                      padding: const EdgeInsets.symmetric(vertical: 18),
                      child: Text(
                        'No render yet. The per-stage breakdown appears here after one runs.',
                        style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
                      ),
                    ),
            ],
          ),
        ),
      ],
      ),
    );
  }

  Widget _photoBody(ColorScheme cs) {
    final target = _state['target'] is Map ? _state['target'] as Map : null;
    final canRender = _busyRole == null && _sourceRoles.isNotEmpty && target != null && _modelStatus['installed'] == true;
    // Build 114. Same shape as the video tab: one pinned preview, a tap-only section bar, panels
    // that all stay mounted, and the primary action in a footer that never scrolls away. The
    // photo tab has three panels because it has three groups of controls; inventing empty ones
    // to match the video tab's five would be layout for its own sake.
    return Padding(
      padding: const EdgeInsets.fromLTRB(12, 4, 12, 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          ConstrainedBox(
            constraints: BoxConstraints(
              maxHeight: MediaQuery.sizeOf(context).height * 0.34,
            ),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(12),
              child: _photoPreview(cs, target),
            ),
          ),
          const SizedBox(height: 6),
          _withMessage(cs, const SizedBox.shrink()),
          const SizedBox(height: 4),
          Expanded(
            child: SectionPanels(
              titles: const ['Render', 'Faces', 'Quality'],
              panels: [
                _photoRenderSection(cs, canRender, target),
                _sourceSection(cs),
                _qualitySection(cs),
              ],
            ),
          ),
          const SizedBox(height: 8),
          _renderFooter(canRender, photo: true),
        ],
      ),
    );
  }

  /// The one action that should never need scrolling.
  Widget _renderFooter(bool canRender, {bool photo = false}) {
    // A Wrap, not a Row. In the old pinned footer this Row had a bounded width and fitted; in a
    // scrolling column on a 320 px screen the two buttons plus the 5s-test button overflow by
    // ~178 px. A Wrap drops the secondary action onto its own line instead of clipping it.
    return Wrap(
      spacing: 8,
      runSpacing: 8,
      crossAxisAlignment: WrapCrossAlignment.center,
      children: [
        SizedBox(
          width: 200,
          child: FilledButton.icon(
            onPressed: canRender ? (photo ? _render : () => _renderVideo()) : null,
            icon: _busyRole != null
                ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                : Icon(photo ? Icons.auto_fix_high : Icons.movie_filter_outlined),
            label: Text(photo ? 'Render V2 photo' : (_busyRole == 'video' ? 'Rendering…' : 'Render V2 video')),
          ),
        ),
        if (!photo)
          OutlinedButton.icon(
            onPressed: canRender ? () => _renderVideo(testClip: true) : null,
            icon: const Icon(Icons.science_outlined, size: 18),
            label: const Text('5s test'),
          ),
      ],
    );
  }

  /// Video preview: side-by-side, shared zoom, inline. Same widget as the Video tab.
  /// Build 124. Playing video: the player sizes its own picture to 30% of the screen and its
  /// transport bar, chips and caption sit below that. Anything else keeps a fixed box.
  Widget _videoPreviewBox(String? input, String? output, bool selected) {
    // Build 125: the whole preview (picture, transport, chips, caption) is one box at 30% of the screen.
    return SizedBox(
      height: MediaQuery.sizeOf(context).height * 0.30,
      child: ClipRRect(
        borderRadius: BorderRadius.circular(12),
        child: _videoPreview(input, output, selected),
      ),
    );
  }

  Widget _videoPreview(String? input, String? output, bool selected) {
    if (_busyRole == 'video') return _liveComparison();
    if (selected && input != null && input.isNotEmpty) {
      // The platform players are the picture here: two independent players, one shared zoom
      // is not possible across platform views, so the comparison is the existing player and
      // the wipe-free framing that goes with it.
      return V2VideoPlayer(key: ValueKey(input), input: input, output: output);
    }
    return InkWell(
      onTap: _busyRole == null ? _pickVideo : null,
      child: SizedBox.expand(
        child: Container(
          decoration: BoxDecoration(color: Colors.black, borderRadius: BorderRadius.circular(12)),
          child: Center(
            child: Text(
              selected ? 'Video preview unavailable' : 'Tap to choose a target video',
              style: const TextStyle(color: Colors.white),
            ),
          ),
        ),
      ),
    );
  }

  /// Photo preview: before/after side by side with a shared zoom, in the tab.
  Widget _photoPreview(ColorScheme cs, Map? target) {
    final thumb = target?['thumbnail'];
    return SideBySideViewer(
      beforeBytes: thumb is Uint8List ? thumb : null,
      afterBytes: _renderPreview,
      beforeLabel: 'Target',
      afterLabel: 'Swapped',
      placeholder: InkWell(
        onTap: _busyRole == null ? () => _pick('target') : null,
        child: const Center(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(Icons.add_photo_alternate_outlined, size: 38, color: Colors.white70),
              SizedBox(height: 8),
              Text('Tap to choose a target photo', style: TextStyle(color: Colors.white)),
            ],
          ),
        ),
      ),
    );
  }

  /// Result and error text, pinned under the picture so it is visible from every section.
  /// Burying it on one page meant a save confirmation could exist without being seen.
  Widget _withMessage(ColorScheme cs, Widget preview) {

    final progress = _video['progress'] is Map ? _video['progress'] as Map : const {};
    final live = progress['timingsMs'] is Map ? progress['timingsMs'] as Map : const {};
    // A finished job reports its totals on the status object, not inside progress, so read both
    // rather than showing zero frames for a render that plainly produced 124.
    final frames = (progress['frames'] as num?)?.toInt() ?? (_video['frames'] as num?)?.toInt() ?? 0;
    final reportedSwapped = (progress['swapped'] as num?)?.toInt() ?? (_video['swapped'] as num?)?.toInt() ?? 0;
    final swapped = reportedSwapped.clamp(0, frames == 0 ? 0 : frames);
    final elapsed = (progress['elapsedMs'] as num?)?.toInt() ?? 0;
    final running = _busyRole == 'video' || live['detect'] is num;
    // The status line is pinned under the picture, so it is readable from any section. It uses
    // the wording the tab already had, so the number never moves or changes name.
    final showProgress = frames > 0 || running || progress.containsKey('elapsedMs');
    // The old "Notes" page lives at the foot of the Render page now, not here: this Column is
    // pinned, and on a 320 px screen two extra lines pushed the Save action out of reach.
    final showSave = _video['outputReady'] == true && _busyRole == null;
    if (_message == null && !showProgress && !showSave) return preview;
    // Build 114. This block used to be bare Text with no surface, so the render summary and the
    // save confirmation were painted straight onto the picture - which is the "text overlapping
    // the preview" report, and the reason the play button underneath could not be pressed. It is
    // now its own opaque card: nothing behind it can bleed through, and taps land on the summary
    // instead of falling through to the video.
    return Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        preview,
        Material(
          color: cs.surfaceContainer,
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
          clipBehavior: Clip.antiAlias,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
        if (showProgress)
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 5, 12, 0),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text(
                  'Render time: ${_seconds(elapsed)}'
                  '${running && progress['phase'] != 'saving' ? ' (running)' : ' (stopped)'}'
                  '${frames > 0 ? ' · $frames processed · $swapped swapped · ${frames - swapped} unchanged' : ''}'
                  // Build 1.1.0.30b: the reason sits under the count, because "432 unchanged"
                  // is a number with no next step. See V2SwapCounter.
                  '${V2SwapCounter.reasonLine(frames, swapped, progress['detectorCounts'])}',
                  style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 11.6),
                ),
                // Both ways out of a render are pinned: keeping the partial file and discarding
                // it are different decisions, and neither should need a page change mid-render.
                // They sit on their own row so a 320 px phone cannot overflow.
                if (_busyRole == 'video' && (!_cancellingVideo || progress['phase'] != 'saving'))
                  Align(
                    alignment: Alignment.centerRight,
                    child: Wrap(
                      spacing: 4,
                      children: [
                        if (progress['phase'] != 'saving' && !_cancellingVideo)
                          TextButton(
                            onPressed: _stoppingToSave ? null : _stopAndSaveVideo,
                            style: TextButton.styleFrom(visualDensity: VisualDensity.compact),
                            child: Text(_stoppingToSave ? 'Stopping and finalizing…' : 'Stop & save partial'),
                          ),
                        TextButton(
                          onPressed: _cancelStuck
                              ? _releaseStuckRender
                              : (_cancellingVideo || _stoppingToSave ? null : _cancelVideo),
                          style: TextButton.styleFrom(visualDensity: VisualDensity.compact),
                          child: Text(_cancelStuck
                              ? 'Release screen'
                              : (_cancellingVideo ? 'Cancelling…' : 'Cancel')),
                        ),
                      ],
                    ),
                  ),
              ],
            ),
          ),
        if (_renderInfo != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 5, 12, 0),
            child: Text(_renderInfo!, style: TextStyle(fontSize: 11.4, color: cs.onSurfaceVariant)),
          ),
        // Whether the result reached the gallery is the thing a user checks, so it is pinned
        // here rather than three sections away on the Progress page.
        if (_video['outputReady'] == true && !running)
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 4, 12, 0),
            child: Row(
              children: [
                Icon(
                  _video['savedToAppGallery'] == true ? Icons.check_circle_rounded : Icons.error_outline_rounded,
                  size: 15,
                  color: _video['savedToAppGallery'] == true ? cs.primary : cs.error,
                ),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    _video['savedToAppGallery'] == true
                        ? 'Saved to App Gallery.'
                        : 'Save not confirmed. Check App Gallery before retrying.',
                    style: const TextStyle(fontSize: 11.6),
                  ),
                ),
                if (_video['savedToAppGallery'] != true)
                  TextButton(
                    onPressed: _busyRole == null ? _saveVideo : null,
                    style: TextButton.styleFrom(visualDensity: VisualDensity.compact),
                    child: const Text('Retry'),
                  ),
              ],
            ),
          ),
            ],
          ),
        ),
        if (_message != null)
        Padding(
          padding: const EdgeInsets.fromLTRB(12, 6, 12, 0),
          child: Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Icon(Icons.info_outline_rounded, size: 15, color: cs.primary),
              const SizedBox(width: 6),
              Expanded(
                child: Text(_message!, style: TextStyle(fontSize: 11.6, height: 1.3, color: cs.onSurfaceVariant)),
              ),
              IconButton(
                tooltip: 'Dismiss',
                visualDensity: VisualDensity.compact,
                onPressed: () => setState(() => _message = null),
                icon: const Icon(Icons.close_rounded, size: 15),
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _renderSection(ColorScheme cs, bool canRender, bool selected) {
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [        if (!canRender && _busyRole == null)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: Text(
              'Select a source photo and a target clip, and install the V2 models.',
              style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
            ),
          ),
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(
              child: OutlinedButton(
                onPressed: _busyRole == null ? _sourcesSheet : null,
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    const Icon(Icons.person_add_alt_1),
                    const Text('Source'),
                    Text('${_sourceRoles.length} photos', style: const TextStyle(fontSize: 11)),
                  ],
                ),
              ),
            ),
            const SizedBox(width: 8),
            Expanded(
              child: OutlinedButton(
                onPressed: _busyRole == null ? _pickVideo : null,
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    const Icon(Icons.video_file_outlined),
                    const Text('Target video'),
                    Text(selected ? '1 selected' : 'Choose one', style: const TextStyle(fontSize: 11)),
                  ],
                ),
              ),
            ),
          ],
        ),
        // Build 123: under the Target video button, not floating at the screen's right edge.
        if (selected)
          Row(
            children: [
              const Expanded(child: SizedBox.shrink()),
              const SizedBox(width: 8),
              Expanded(
                child: TextButton.icon(
                  onPressed: _busyRole == null ? _resetV2Video : null,
                  icon: const Icon(Icons.eject_outlined, size: 16),
                  label: const Text('Remove clip', overflow: TextOverflow.ellipsis),
                ),
              ),
            ],
          ),
        const SizedBox(height: 4),
        if (selected && _lastTimings() != null)
          Padding(
            padding: const EdgeInsets.only(bottom: 6),
            child: Text(_stageSplitLine(), style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant, height: 1.35)),
          ),
        // Shown whenever there is a clip, a job, or a finished number to report. Gating it on
        // "selected" alone hid it in the test above, where a job is running without a clip.
        if (selected || _busyRole == 'video' || _lastRenderDuration != null)
          RenderClockBar(
            running: _busyRole == 'video',
            finished: _lastRenderDuration != null && _busyRole == null,
            elapsed: _busyRole == 'video' ? _renderClock.elapsed : (_lastRenderDuration ?? Duration.zero),
            estimate: _estimateTotal(),
            framesDone: _framesDone(),
            framesTotal: _framesTotal(),
            endedBecause: _lastEndedBecause,
          ),
        if (selected)
          Padding(
            padding: const EdgeInsets.only(top: 4),
            child: Text(
              'The 5s test renders the start of the clip to a separate file in App Gallery.',
              style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
            ),
          ),
  _privacyNote(cs),
      ],
    );
  }

  Widget _photoRenderSection(ColorScheme cs, bool canRender, Map? target) {
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [        Row(
          children: [
            Expanded(
              child: OutlinedButton.icon(
                onPressed: _busyRole == null ? _sourcesSheet : null,
                icon: const Icon(Icons.person_add_alt_1),
                label: Text('Source · ${_sourceRoles.length}'),
              ),
            ),
            const SizedBox(width: 8),
            Expanded(
              child: OutlinedButton.icon(
                onPressed: _busyRole == null ? () => _pick('target') : null,
                icon: const Icon(Icons.photo_outlined),
                label: const Text('Target photo'),
              ),
            ),
          ],
        ),
        if (target != null)
          Align(
            alignment: Alignment.centerRight,
            child: TextButton.icon(
              onPressed: _busyRole == null ? () => _clear('target') : null,
              icon: const Icon(Icons.close),
              label: const Text('Clear target photo'),
            ),
          ),
        if (!canRender && _busyRole == null)
          Text(
            'Pick a source photo, a target photo, and install the V2 models.',
            style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
          ),
        if (_renderPreview == null && _renderInfo == null)
          Padding(
            padding: const EdgeInsets.only(top: 12),
            child: Text(
              'The swapped photo appears above as soon as it is rendered.',
              style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant),
            ),
          ),
        // These two lived on the old photo workspace and must not disappear with it.
        // Full width, one per row: side by side on a 320 px phone the long save label wrapped
        // into a 180 px-tall button that fell off the bottom of the screen.
        //
        // Always built, disabled until there is something to save. It used to be inserted only
        // once a preview existed, which in a lazy scrolling column meant it appeared above the
        // current scroll position and the user never saw it.
        OutlinedButton.icon(
          onPressed: _busyRole == null && _renderPreview != null ? _savePhoto : null,
          icon: const Icon(Icons.save_alt_rounded, size: 18),
          label: const Text('Save full-resolution photo to phone gallery', textAlign: TextAlign.center),
        ),
        const SizedBox(height: 8),
        OutlinedButton.icon(
          onPressed: _busyRole == null && target != null ? _inspectPhotoStages : null,
          icon: const Icon(Icons.analytics_outlined, size: 18),
          label: const Text('Inspect photo stages'),
        ),
        Padding(
          padding: const EdgeInsets.only(top: 6),
          child: Text(
            'Local and temporary. Up to 4 sources; 4.2 MP target, 12 MP combined.',
            style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
          ),
        ),
      ],
    );
  }

  Widget _sourceSection(ColorScheme cs) {
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [
        // Face lock sits at the top of Faces, as on the Video tab.
        _v2FaceLockTile(),
        const SizedBox(height: 10),
        Text('Identity sources', style: TextStyle(fontWeight: FontWeight.w700, color: cs.onSurfaceVariant, fontSize: 12.5)),
        const SizedBox(height: 6),
        for (final role in _sourceRoles)
          Builder(
            builder: (context) {
              final slot = _state[role] is Map ? _state[role] as Map : null;
              final bytes = slot?['thumbnail'];
              final label = role == 'source' ? 'Photo 1' : 'Photo ${role.substring(6)}';
              return ListTile(
                contentPadding: EdgeInsets.zero,
                leading: bytes is Uint8List
                    ? ClipRRect(borderRadius: BorderRadius.circular(6), child: Image.memory(bytes, width: 44, height: 44, fit: BoxFit.cover))
                    : const Icon(Icons.person_outline),
                title: Text(label),
                subtitle: Text(slot == null ? 'Not selected' : 'Face detected'),
                trailing: IconButton(
                  tooltip: 'Clear $label',
                  icon: const Icon(Icons.close),
                  onPressed: _busyRole == null ? () async { await _clear(role); } : null,
                ),
              );
            },
          ),
        OutlinedButton.icon(
          onPressed: _busyRole == null ? _sourcesSheet : null,
          icon: const Icon(Icons.add_photo_alternate_outlined),
          label: const Text('Manage source photos'),
        ),
      ],
    );
  }

  Widget _trimSection(ColorScheme cs, bool selected) {
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [        if (selected) _trimCard(cs) else Text('Choose a target clip to trim it.', style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant)),
      ],
    );
  }

  Widget _qualitySection(ColorScheme cs) {
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [        Text('Face mask crop', style: TextStyle(fontWeight: FontWeight.w700, color: cs.onSurfaceVariant, fontSize: 12.5)),
        _cropSlider('Top', _cropTop, (v) => setState(() => _cropTop = v)),
        _cropSlider('Bottom', _cropBottom, (v) => setState(() => _cropBottom = v)),
        _cropSlider('Left', _cropLeft, (v) => setState(() => _cropLeft = v)),
        _cropSlider('Right', _cropRight, (v) => setState(() => _cropRight = v)),
        const SizedBox(height: 6),
        // Video only. The owner reported this switch as inert, and on the path it was being
        // offered on the Photo tab it was: the still render sends `renderPreview`, which reads
        // only `modelThreads`. The video job does read it, so the switch belongs on the tab
        // that has the guard, with a line that says which tab that is.
        // Build 114. This switch used to be behind `if (!_photoMode)`, with a footnote on the
        // photo path claiming the guard did not apply there. The native side has always honoured
        // it on both paths (MainActivity passes `eyeGuard` to V2ExperimentalRender), so the
        // control is now offered wherever the behaviour exists instead of being hidden next to a
        // sentence that contradicted it.
        ...[
          SwitchListTile(
            contentPadding: EdgeInsets.zero,
            title: const Text('Keep the target\'s brows and lashes'),
            subtitle: const Text(
              'The swap paints its own brows over the ones already there, which is what flicks at '
              'the eye line. This hands the eye band back to the original frame. It applies to '
              'photo and video renders alike - the old label claimed video only, and the code '
              'never matched that claim. Off by default since build 114.',
            ),
            value: _eyeGuard,
            onChanged: _busyRole == null ? (v) => setState(() => _eyeGuard = v) : null,
          ),
        ],
        const SizedBox(height: 6),
        Text(
          'Measurement and experiment switches live on the settings sheet.',
          style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
        ),
        TextButton.icon(
          onPressed: _busyRole == null ? _settingsSheet : null,
          icon: const Icon(Icons.tune, size: 18),
          label: const Text('Open V2 settings'),
        ),
      ],
    );
  }

  Widget _progressSection(ColorScheme cs) {
    // Progress is a live fact, so it is pinned under the picture (see _withMessage) and this page
    // carries only the per-stage breakdown. The old single page had one copy of the summary, so
    // pinning it here as well would have shown two.
    final ready = _busyRole == 'video' || _video['outputReady'] == true || _video['report'] is Map ||
        (_video['progress'] is Map && (_video['progress'] as Map)['elapsedMs'] is num);
    return Column(crossAxisAlignment: CrossAxisAlignment.stretch, children: [        if (_busyRole != null && _busyRole != 'video') const LinearProgressIndicator(),
        // The page itself is only built when `ready`, so there is no empty state to write.
        if (ready) _progressPanel(cs),
      ],
    );
  }

  /// The privacy sentence that used to be the "Notes" page.
  ///
  /// Build 1.1.0.30f: the same words, one line under the preview instead of a tab in the
  /// switcher. Nothing was deleted, and it is now where a note belongs - next to the thing it
  /// describes rather than behind a page you have to leave the picture to read.
  Widget _privacyNote(ColorScheme cs) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(4, 6, 4, 0),
      child: Text(
        'Everything stays on this device. Failure reports are readable here and can be '
        'cleared; gallery videos are never touched by that.',
        style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant, height: 1.35),
      ),
    );
  }

  /// True while this tab has a report worth opening: rendering, finished, or an output to
  /// look at. The same condition the Progress page used to fake with "Nothing has been
  /// rendered on this tab yet."
  bool get _v2ShowProgress =>
      _busyRole == 'video' ||
      _video['outputReady'] == true ||
      _video['report'] is Map ||
      (_video['progress'] is Map &&
          (_video['progress'] as Map)['elapsedMs'] is num);

  /// One mask-crop slider. Percent of the face crop removed from that side.
  /// Capped at 45 so a single slider can never wipe the whole face; V2MaskCrop rejects
  /// combinations that would, rather than silently rendering nothing.
  Widget _cropSlider(String label, double value, ValueChanged<double> onChanged) {
    return Row(
      children: [
        SizedBox(width: 64, child: Text(label, style: const TextStyle(fontSize: 13))),
        Expanded(
          child: Slider(
            value: value,
            max: 45,
            divisions: 45,
            label: '${value.round()}%',
            onChanged: _busyRole == null ? onChanged : null,
            // A drag that starts 36px in can carry the finger past 86px and land as a
            // horizontal page swipe instead of an adjustment — the same class of bug that
            // the old side-menu was added to dodge in the Studio brush. Hold the page still
            // for the whole drag, then release it.
            onChangeStart: (_) => widget.onTabSwipeLockChanged?.call(true),
            onChangeEnd: (_) => widget.onTabSwipeLockChanged?.call(false),
          ),
        ),
        SizedBox(
          width: 44,
          child: Text('${value.round()}%',
              textAlign: TextAlign.end, style: const TextStyle(fontSize: 13)),
        ),
      ],
    );
  }
}
