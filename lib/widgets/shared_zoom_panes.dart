import 'package:material_ui/material_ui.dart';

/// Two panes held together under one zoom and one pan.
///
/// [SideBySideViewer] gets this for free because both of its panes are images inside a single
/// [InteractiveViewer]. The V2 video comparison cannot: its panes are Android platform views
/// (`turboswap/inline_video`), and a platform view cannot join an [InteractiveViewer]'s
/// transform - the native surface is composited by the platform, not by Flutter.
///
/// So this wrapper applies the transform in Flutter, above both panes, from one matrix. The
/// consequences that matter:
///
///  * Both panes always receive the *same* matrix, so a zoom cannot separate them. The split
///    stays at the same relative position and the same pixel stays under the finger on both
///    sides - "identical on both" rather than merely "zoomed".
///  * The transform is clamped to the box, so panning cannot slide a pane out from under the
///    divider or leave a black gap where a picture used to be.
///  * Tap handling is untouched: the panes' own transport controls sit below this wrapper in
///    z-order, and the zoom handles are the only things that steal a gesture.
///
/// Pinch is offered but not relied on. A native video surface can claim a two-finger gesture
/// before Flutter sees it, which is not something this widget can decide - so zoom in, zoom out
/// and reset are also buttons, and they always work.
class SharedZoomPanes extends StatefulWidget {
  /// The panes, left to right. They are laid out in a [Row] of equal shares, exactly once, so
  /// the split cannot drift.
  final List<Widget> children;

  /// Gap between panes, in logical pixels. Drawn as a solid divider, never as a wipe.
  final double gap;

  /// Highest zoom. Beyond about 6x a 1080p clip is just pixels.
  final double maxScale;

  /// Corner radius, so this matches [SideBySideViewer] in the same tab.
  final double radius;

  /// Show the +/-/reset handles. Off when a caller draws its own.
  final bool showHandles;

  const SharedZoomPanes({
    super.key,
    required this.children,
    this.gap = 2,
    this.maxScale = 6,
    this.radius = 14,
    this.showHandles = true,
  });

  @override
  State<SharedZoomPanes> createState() => SharedZoomPanesState();
}

class SharedZoomPanesState extends State<SharedZoomPanes> {
  /// The one matrix both panes are drawn with.
  double _scale = 1;
  Offset _offset = Offset.zero;
  Size _box = Size.zero;

  /// The gesture's starting state, captured once per pinch.
  double _startScale = 1;
  Offset _startOffset = Offset.zero;
  Offset _startFocal = Offset.zero;

  double get scale => _scale;
  Offset get offset => _offset;
  bool get zoomed => _scale > 1.001 || _offset.distance > 0.5;

  /// Puts both panes back to the fitted, centred view.
  void reset() {
    if (!zoomed) return;
    setState(() {
      _scale = 1;
      _offset = Offset.zero;
    });
  }

  void zoomBy(double factor) {
    _setScale(_scale * factor, focal: _box.center(Offset.zero));
  }

  /// Keeps the point under [focal] where it is, which is what makes a pinch feel attached to
  /// the finger rather than to the widget.
  void _setScale(double scale, {required Offset focal}) {
    final next = scale.clamp(1.0, widget.maxScale);
    if ((next - _scale).abs() < 0.0001) return;
    final ratio = next / _scale;
    final local = focal - _box.center(Offset.zero);
    setState(() {
      _offset = _clamp(local - local * ratio + _offset * ratio, next);
      _scale = next;
    });
  }

  /// Panning is bounded by how much of the picture is off-screen at this zoom, so a pane can
  /// never be dragged away from its twin or off the card.
  Offset _clamp(Offset offset, double scale) {
    final maxX = _box.width * (scale - 1) / (2 * scale);
    final maxY = _box.height * (scale - 1) / (2 * scale);
    return Offset(
      offset.dx.clamp(-maxX, maxX),
      offset.dy.clamp(-maxY, maxY),
    );
  }

  void _onScaleStart(ScaleStartDetails d) {
    _startScale = _scale;
    _startOffset = _offset;
    _startFocal = d.localFocalPoint;
  }

  void _onScaleUpdate(ScaleUpdateDetails d) {
    final next = (_startScale * d.scale).clamp(1.0, widget.maxScale);
    final ratio = next / _startScale;
    final moved = d.localFocalPoint - _startFocal;
    final anchor = _startFocal - _box.center(Offset.zero);
    setState(() {
      _scale = next;
      _offset = _clamp(_startOffset * ratio + moved + anchor * (1 - ratio), next);
    });
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return LayoutBuilder(
      builder: (context, constraints) {
        _box = Size(constraints.maxWidth, constraints.maxHeight);
        final panes = <Widget>[];
        for (var i = 0; i < widget.children.length; i++) {
          if (i > 0) {
            panes.add(SizedBox(
              width: widget.gap,
              child: ColoredBox(color: Theme.of(context).dividerColor),
            ));
          }
          panes.add(Expanded(child: widget.children[i]));
        }
        return ClipRRect(
          borderRadius: BorderRadius.circular(widget.radius),
          child: ColoredBox(
            color: Colors.black,
            child: Stack(
              children: [
                Positioned.fill(
                  child: GestureDetector(
                    behavior: HitTestBehavior.translucent,
                    onScaleStart: _onScaleStart,
                    onScaleUpdate: _onScaleUpdate,
                    onDoubleTap: zoomed ? reset : () => zoomBy(2.5),
                    // The transform sits above both children at once: one matrix, one split.
                    child: Transform(
                      alignment: Alignment.center,
                      transform: Matrix4.identity()
                        ..translateByDouble(_offset.dx, _offset.dy, 0, 1)
                        ..scaleByDouble(_scale, _scale, 1, 1),
                      child: Row(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: panes,
                      ),
                    ),
                  ),
                ),
                if (widget.showHandles)
                  Positioned(
                    right: 4,
                    bottom: 4,
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        _handle(
                          context,
                          cs,
                          icon: Icons.zoom_out_rounded,
                          tooltip: 'Zoom out',
                          onTap: zoomed ? () => zoomBy(1 / 1.6) : null,
                        ),
                        _handle(
                          context,
                          cs,
                          icon: Icons.zoom_in_rounded,
                          tooltip: 'Zoom in',
                          onTap: _scale >= widget.maxScale ? null : () => zoomBy(1.6),
                        ),
                        _handle(
                          context,
                          cs,
                          icon: Icons.zoom_out_map_rounded,
                          tooltip: zoomed ? 'Reset zoom' : 'Pinch, double-tap or use +/- to zoom both sides',
                          onTap: zoomed ? reset : null,
                        ),
                      ],
                    ),
                  ),
              ],
            ),
          ),
        );
      },
    );
  }

  Widget _handle(
    BuildContext context,
    ColorScheme cs, {
    required IconData icon,
    required String tooltip,
    required VoidCallback? onTap,
  }) {
    return IconButton(
      tooltip: tooltip,
      onPressed: onTap,
      visualDensity: VisualDensity.compact,
      style: IconButton.styleFrom(
        backgroundColor: Colors.black54,
        foregroundColor: Colors.white,
        disabledForegroundColor: Colors.white38,
      ),
      icon: Icon(icon, size: 19),
    );
  }
}
