import 'dart:io';
import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../services/engine_bridge.dart';

/// A face the owner picked to keep in a multi-person video.
///
/// [kps] holds 10 values: eyeL, eyeR, nose, mouthL, mouthR, each as x and y, in units of the
/// frame WIDTH (both divided by the width), so the frame aspect is preserved.
class FaceLockChoice {
  const FaceLockChoice({
    required this.kps,
    required this.embedding,
    required this.faceNumber,
    required this.timeMs,
  });

  final List<double> kps;

  /// ArcFace identity of the picked face (512 values, normalised). The lock matches later
  /// frames against it, so a different person is never swapped in its place.
  final List<double> embedding;

  /// 1-based number shown on the picker, counted left to right in that frame.
  final int faceNumber;
  final int timeMs;
}

/// The faces found in one frame, as returned by the probe.
class FaceLockFrame {
  const FaceLockFrame({
    required this.thumbPath,
    required this.aspect,
    required this.faces,
    required this.embeddings,
    this.identityAvailable = true,
    this.identityStatus = 'ok',
  });

  /// False when face recognition (ArcFace) could not produce an identity, so no face can be locked.
  final bool identityAvailable;

  /// The first failing step reported by the engine, or 'ok'.
  final String identityStatus;

  /// ArcFace embedding per face, in the same order as [faces]. Empty when unavailable.
  final List<List<double>> embeddings;

  final String thumbPath;

  /// Frame width divided by frame height.
  final double aspect;

  /// Each entry is 10 values in frame-width units.
  final List<List<double>> faces;
}

/// Centre of a face in display units: x across the width (0..1), y across the height (0..1).
/// Frame-width units make y need the aspect factor to become a fraction of the height.
({double x, double y}) faceCentreForDisplay(List<double> kps, double aspect) {
  var sx = 0.0;
  var sy = 0.0;
  for (var i = 0; i < 5; i++) {
    sx += kps[i * 2];
    sy += kps[i * 2 + 1];
  }
  return (x: sx / 5, y: (sy / 5) * aspect);
}

/// Index of the face whose centre is nearest a tap, or null when there are no faces.
/// [tapX] and [tapY] are fractions (0..1) of the displayed frame's width and height.
int? nearestFaceIndex(
  List<List<double>> faces,
  double tapX,
  double tapY,
  double aspect,
) {
  int? best;
  var bestDist = double.infinity;
  for (var i = 0; i < faces.length; i++) {
    final c = faceCentreForDisplay(faces[i], aspect);
    final dx = c.x - tapX;
    final dy = c.y - tapY;
    final d = dx * dx + dy * dy;
    if (d < bestDist) {
      bestDist = d;
      best = i;
    }
  }
  return best;
}

/// Distance between the eyes, in frame-width units (never zero).
double eyeDistanceOf(List<double> kps) {
  final dx = kps[2] - kps[0];
  final dy = kps[3] - kps[1];
  return math.max(1e-6, math.sqrt(dx * dx + dy * dy));
}

/// Box that frames a face for drawing, in frame-width units: left, top, right, bottom.
/// Margins are a fraction of the eye distance, so the box covers hair and chin.
List<double> faceBoxWidthUnits(List<double> kps) {
  var minX = kps[0];
  var maxX = kps[0];
  var minY = kps[1];
  var maxY = kps[1];
  for (var i = 0; i < 5; i++) {
    final x = kps[i * 2];
    final y = kps[i * 2 + 1];
    if (x < minX) minX = x;
    if (x > maxX) maxX = x;
    if (y < minY) minY = y;
    if (y > maxY) maxY = y;
  }
  final e = eyeDistanceOf(kps);
  // Sideways 0.8 eye distances, up to the hairline 1.4, down to the chin 1.2.
  return [minX - e * 0.8, minY - e * 1.4, maxX + e * 0.8, maxY + e * 1.2];
}

/// "m:ss" for a time in milliseconds.
String formatLockTime(int ms) {
  final total = (ms / 1000).round();
  final m = total ~/ 60;
  final s = total % 60;
  return '$m:${s.toString().padLeft(2, '0')}';
}

/// Shows the face picker and returns the chosen face, or null when cancelled.
///
/// [source] is 'video' for the Video tab target or 'v2' for the V2 tab's own video. [durationMs]
/// bounds the time slider. [initialMs] is the frame to open on.
Future<FaceLockChoice?> showFaceLockPicker(
  BuildContext context, {
  required String source,
  required int durationMs,
  required int initialMs,
}) {
  return showModalBottomSheet<FaceLockChoice>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    builder: (_) => _FaceLockSheet(
      source: source,
      durationMs: durationMs,
      initialMs: initialMs,
    ),
  );
}

class _FaceLockSheet extends StatefulWidget {
  const _FaceLockSheet({
    required this.source,
    required this.durationMs,
    required this.initialMs,
  });

  final String source;
  final int durationMs;
  final int initialMs;

  @override
  State<_FaceLockSheet> createState() => _FaceLockSheetState();
}

class _FaceLockSheetState extends State<_FaceLockSheet> {
  late double _timeMs;
  FaceLockFrame? _frame;
  bool _loading = false;
  bool _failed = false;
  int? _selected;
  int _requestId = 0;

  @override
  void initState() {
    super.initState();
    final max = widget.durationMs.toDouble();
    _timeMs = widget.initialMs.toDouble().clamp(0.0, max > 0 ? max : 0.0);
    _probe(_timeMs.round());
  }

  Future<void> _probe(int ms) async {
    final id = ++_requestId;
    setState(() {
      _loading = true;
      _failed = false;
      _selected = null;
    });
    final res = await EngineBridge.probeVideoFaces(ms, source: widget.source);
    if (!mounted || id != _requestId) return;
    final thumb = res?['thumb']?.toString();
    final w = (res?['width'] as num?)?.toDouble() ?? 0;
    final h = (res?['height'] as num?)?.toDouble() ?? 0;
    final rawFaces = (res?['faces'] as List?) ?? const [];
    final faces = <List<double>>[];
    final embeddings = <List<double>>[];
    for (final f in rawFaces) {
      final kps = (f is Map ? f['kps'] : null) as List?;
      if (kps == null || kps.length < 10) continue;
      faces.add(kps.take(10).map((v) => (v as num).toDouble()).toList());
      final emb = (f is Map ? f['emb'] : null) as List?;
      embeddings.add(emb == null || emb.length != 512
          ? const <double>[]
          : emb.map((v) => (v as num).toDouble()).toList());
    }
    setState(() {
      _loading = false;
      if (thumb == null || w <= 0 || h <= 0) {
        _frame = null;
        _failed = true;
      } else {
        _frame = FaceLockFrame(
          thumbPath: thumb,
          aspect: w / h,
          faces: faces,
          embeddings: embeddings,
          identityAvailable: res?['identity'] != false,
          identityStatus: res?['identityStatus']?.toString() ?? 'ok',
        );
      }
    });
  }

  void _onTapFrame(Offset local, Size size) {
    final frame = _frame;
    if (frame == null || frame.faces.isEmpty) return;
    final i = nearestFaceIndex(
      frame.faces,
      local.dx / size.width,
      local.dy / size.height,
      frame.aspect,
    );
    if (i != null) setState(() => _selected = i);
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final frame = _frame;
    final maxMs = widget.durationMs.toDouble();
    final faceCount = frame?.faces.length ?? 0;
    final selected = _selected;

    return SafeArea(
      child: SingleChildScrollView(
        padding: EdgeInsets.fromLTRB(
          16,
          8,
          16,
          16 + MediaQuery.of(context).viewInsets.bottom,
        ),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(
              'Choose the face to keep',
              style: Theme.of(context).textTheme.titleMedium?.copyWith(
                    fontWeight: FontWeight.w800,
                  ),
            ),
            const SizedBox(height: 4),
            Text(
              'Tap a face or pick its number. Other people in the video are left untouched, '
              'and while the chosen face is hidden its frames stay as they were.',
              style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
            ),
            const SizedBox(height: 10),
            if (maxMs > 0) ...[
              Row(
                children: [
                  Text(
                    'Frame ${formatLockTime(_timeMs.round())}',
                    style: const TextStyle(fontWeight: FontWeight.w600),
                  ),
                  Expanded(
                    child: Slider(
                      value: _timeMs.clamp(0.0, maxMs),
                      min: 0,
                      max: maxMs,
                      onChanged: _loading ? null : (v) => setState(() => _timeMs = v),
                      onChangeEnd: _loading ? null : (v) => _probe(v.round()),
                    ),
                  ),
                ],
              ),
            ],
            if (_loading)
              const SizedBox(
                height: 180,
                child: Center(child: CircularProgressIndicator()),
              )
            else if (_failed || frame == null)
              SizedBox(
                height: 120,
                child: Center(
                  child: Text(
                    'Could not read this frame. Move the slider and try again.',
                    textAlign: TextAlign.center,
                    style: TextStyle(color: cs.onSurfaceVariant),
                  ),
                ),
              )
            else if (faceCount == 0)
              SizedBox(
                height: 120,
                child: Center(
                  child: Text(
                    'No faces in this frame. Move the slider to a frame with a face.',
                    textAlign: TextAlign.center,
                    style: TextStyle(color: cs.onSurfaceVariant),
                  ),
                ),
              )
            else ...[
              LayoutBuilder(
                builder: (context, constraints) {
                  final size = Size(
                    constraints.maxWidth,
                    constraints.maxWidth / frame.aspect,
                  );
                  return GestureDetector(
                    behavior: HitTestBehavior.opaque,
                    onTapUp: (d) => _onTapFrame(d.localPosition, size),
                    child: SizedBox(
                      width: size.width,
                      height: size.height,
                      child: Stack(
                        fit: StackFit.expand,
                        children: [
                          Image.file(
                            File(frame.thumbPath),
                            fit: BoxFit.fill,
                            gaplessPlayback: true,
                          ),
                          CustomPaint(
                            painter: _FaceBoxPainter(
                              faces: frame.faces,
                              selected: selected,
                              color: cs.primary,
                            ),
                          ),
                        ],
                      ),
                    ),
                  );
                },
              ),
              const SizedBox(height: 10),
              Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (var i = 0; i < faceCount; i++)
                    ChoiceChip(
                      label: Text('Face ${i + 1}'),
                      selected: selected == i,
                      onSelected: (_) => setState(() => _selected = i),
                    ),
                ],
              ),
            ],
            if (frame != null && faceCount > 0 && !frame.identityAvailable) ...[
              const SizedBox(height: 10),
              Text(
                frame.identityStatus == 'ok'
                    ? 'Face recognition runs, but no face in this frame could be matched. '
                        'Move to another frame and try again.'
                    : 'Face lock cannot use face recognition on this phone. Reason: '
                        '${frame.identityStatus}.',
                style: TextStyle(fontSize: 12.5, color: cs.error, fontWeight: FontWeight.w600),
              ),
            ],
            const SizedBox(height: 14),
            Row(
              children: [
                Expanded(
                  child: OutlinedButton(
                    onPressed: () => Navigator.of(context).pop(),
                    child: const Text('Cancel'),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: FilledButton(
                    // A lock needs the face's identity. Without it the hard lock cannot work,
                    // so the button stays off instead of falling back to position only.
                    onPressed: (frame == null || selected == null ||
                            frame.embeddings.length <= selected ||
                            frame.embeddings[selected].isEmpty)
                        ? null
                        : () => Navigator.of(context).pop(
                              FaceLockChoice(
                                kps: frame.faces[selected],
                                embedding: frame.embeddings[selected],
                                faceNumber: selected + 1,
                                timeMs: _timeMs.round(),
                              ),
                            ),
                    child: Text(
                      selected == null
                          ? 'Lock to a face'
                          : 'Lock to face ${selected + 1}',
                    ),
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _FaceBoxPainter extends CustomPainter {
  _FaceBoxPainter({
    required this.faces,
    required this.selected,
    required this.color,
  });

  final List<List<double>> faces;
  final int? selected;
  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    // Frame-width units scale by the width for both axes.
    final scale = size.width;
    for (var i = 0; i < faces.length; i++) {
      final b = faceBoxWidthUnits(faces[i]);
      final rect = Rect.fromLTRB(b[0] * scale, b[1] * scale, b[2] * scale, b[3] * scale);
      final isSel = selected == i;
      final paint = Paint()
        ..style = PaintingStyle.stroke
        ..strokeWidth = isSel ? 3 : 1.5
        ..color = isSel ? color : Colors.white.withValues(alpha: 0.85);
      canvas.drawRRect(RRect.fromRectAndRadius(rect, const Radius.circular(6)), paint);
      final label = TextPainter(
        text: TextSpan(
          text: '${i + 1}',
          style: TextStyle(
            color: Colors.white,
            fontWeight: FontWeight.w800,
            fontSize: 13,
            backgroundColor: isSel ? color : Colors.black54,
          ),
        ),
        textDirection: TextDirection.ltr,
      )..layout();
      label.paint(canvas, Offset(rect.left + 4, rect.top + 2));
    }
  }

  @override
  bool shouldRepaint(covariant _FaceBoxPainter old) =>
      old.faces != faces || old.selected != selected || old.color != color;
}
