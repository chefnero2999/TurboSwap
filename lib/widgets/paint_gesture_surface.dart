import 'package:flutter/gestures.dart';
import 'package:material_ui/material_ui.dart';

/// Claims touch gestures only while a painting tool is active. In review mode,
/// the parent scroll view and page navigation keep their normal behavior.
class PaintGestureSurface extends StatefulWidget {
  const PaintGestureSurface({
    super.key,
    required this.enabled,
    required this.onStart,
    required this.onMove,
    required this.onEnd,
    required this.child,
  });

  final bool enabled;
  final ValueChanged<Offset> onStart;
  final ValueChanged<Offset> onMove;
  final VoidCallback onEnd;
  final Widget child;

  @override
  State<PaintGestureSurface> createState() => _PaintGestureSurfaceState();
}

class _PaintGestureSurfaceState extends State<PaintGestureSurface> {
  int? _pointer;

  @override
  void didUpdateWidget(covariant PaintGestureSurface oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.enabled && !widget.enabled && _pointer != null) {
      _pointer = null;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) widget.onEnd();
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    if (!widget.enabled) return widget.child;
    return RawGestureDetector(
      behavior: HitTestBehavior.opaque,
      gestures: <Type, GestureRecognizerFactory>{
        EagerGestureRecognizer:
            GestureRecognizerFactoryWithHandlers<EagerGestureRecognizer>(
              () => EagerGestureRecognizer(),
              (recognizer) {},
            ),
      },
      child: Listener(
        behavior: HitTestBehavior.opaque,
        onPointerDown: (event) {
          if (_pointer != null) return;
          _pointer = event.pointer;
          widget.onStart(event.localPosition);
        },
        onPointerMove: (event) {
          if (_pointer == event.pointer) widget.onMove(event.localPosition);
        },
        onPointerUp: (event) {
          if (_pointer != event.pointer) return;
          _pointer = null;
          widget.onEnd();
        },
        onPointerCancel: (event) {
          if (_pointer != event.pointer) return;
          _pointer = null;
          widget.onEnd();
        },
        child: widget.child,
      ),
    );
  }
}
