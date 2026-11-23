import 'dart:io';
import 'package:material_ui/material_ui.dart';

class ScreenAlignedSplitClipper extends CustomClipper<Rect> {
  final ValueNotifier<double> splitFraction;
  final TransformationController transformController;
  final Size viewportSize;

  ScreenAlignedSplitClipper({
    required this.splitFraction,
    required this.transformController,
    required this.viewportSize,
  }) : super(reclip: Listenable.merge([splitFraction, transformController]));

  @override
  Rect getClip(Size size) {
    final m = transformController.value;
    final scale = m.getMaxScaleOnAxis().clamp(0.5, 16.0);
    final tx = m.storage[12];
    final screenX = viewportSize.width * splitFraction.value;
    final childX = ((screenX - tx) / scale).clamp(0.0, size.width);
    return Rect.fromLTRB(childX, 0.0, size.width, size.height);
  }

  @override
  bool shouldReclip(covariant ScreenAlignedSplitClipper oldClipper) =>
      oldClipper.viewportSize != viewportSize;
}

class ZoomLightboxPage extends StatefulWidget {
  final String resultPath;
  final String? origPath;
  final String title;
  final String? subtitle;
  final VoidCallback? onExportGallery;
  final VoidCallback? onShare;

  const ZoomLightboxPage({
    super.key,
    required this.resultPath,
    this.origPath,
    required this.title,
    this.subtitle,
    this.onExportGallery,
    this.onShare,
  });

  @override
  State<ZoomLightboxPage> createState() => _ZoomLightboxPageState();
}

class _ZoomLightboxPageState extends State<ZoomLightboxPage> {
  final TransformationController _txCtrl = TransformationController();
  final ValueNotifier<double> _split = ValueNotifier<double>(0.5);
  bool _compareSplit = false;
  bool _peekOriginal = false;

  @override
  void initState() {
    super.initState();
    _compareSplit = widget.origPath != null && File(widget.origPath!).existsSync();
  }

  @override
  void dispose() {
    _txCtrl.dispose();
    _split.dispose();
    super.dispose();
  }

  void _toggleDoubleTapZoom(TapDownDetails details, Size size) {
    final curScale = _txCtrl.value.getMaxScaleOnAxis();
    if (curScale > 1.2) {
      _txCtrl.value = Matrix4.identity();
    } else {
      final p = details.localPosition;
      const z = 3.0;
      final tx = -p.dx * (z - 1.0);
      final ty = -p.dy * (z - 1.0);
      _txCtrl.value = Matrix4.identity()
        ..translateByDouble(tx, ty, 0.0, 1.0)
        ..scaleByDouble(z, z, 1.0, 1.0);
    }
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final hasOrig = widget.origPath != null && File(widget.origPath!).existsSync();
    TapDownDetails? lastTap;

    return Scaffold(
      backgroundColor: Colors.black,
      appBar: AppBar(
        backgroundColor: Colors.black.withValues(alpha: 0.78),
        foregroundColor: Colors.white,
        title: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(widget.title, style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w800)),
            if (widget.subtitle != null && widget.subtitle!.isNotEmpty)
              Text(widget.subtitle!, style: const TextStyle(fontSize: 11.5, color: Colors.white70)),
          ],
        ),
        actions: [
          if (hasOrig)
            IconButton(
              tooltip: _compareSplit ? 'Full Result' : 'Split Compare',
              onPressed: () => setState(() => _compareSplit = !_compareSplit),
              icon: Icon(_compareSplit ? Icons.crop_free_rounded : Icons.compare_rounded),
            ),
          if (widget.onShare != null)
            IconButton(
              tooltip: 'Share',
              onPressed: widget.onShare,
              icon: const Icon(Icons.share_rounded),
            ),
          if (widget.onExportGallery != null)
            IconButton(
              tooltip: 'Export to Android Gallery',
              onPressed: widget.onExportGallery,
              icon: const Icon(Icons.save_alt_rounded),
            ),
        ],
      ),
      body: SafeArea(
        child: LayoutBuilder(
          builder: (context, constraints) {
            final vp = constraints.biggest;
            return Stack(
              fit: StackFit.expand,
              children: [
                GestureDetector(
                  onTapDown: (d) => lastTap = d,
                  onDoubleTap: () {
                    if (lastTap != null) _toggleDoubleTapZoom(lastTap!, vp);
                  },
                  onLongPressStart: hasOrig ? (_) => setState(() => _peekOriginal = true) : null,
                  onLongPressEnd: hasOrig ? (_) => setState(() => _peekOriginal = false) : null,
                  child: InteractiveViewer(
                    transformationController: _txCtrl,
                    minScale: 1.0,
                    maxScale: 8.0,
                    child: SizedBox(
                      width: vp.width,
                      height: vp.height,
                      child: Stack(
                        fit: StackFit.expand,
                        children: [
                          if (hasOrig)
                            Image.file(
                              File(widget.origPath!),
                              key: ValueKey('orig_${widget.origPath}'),
                              gaplessPlayback: true,
                              fit: BoxFit.contain,
                            ),
                          if (!_peekOriginal)
                            _compareSplit && hasOrig
                                ? ClipRect(
                                    clipper: ScreenAlignedSplitClipper(
                                      splitFraction: _split,
                                      transformController: _txCtrl,
                                      viewportSize: vp,
                                    ),
                                    child: Image.file(
                                      File(widget.resultPath),
                                      key: ValueKey('res_${widget.resultPath}'),
                                      gaplessPlayback: true,
                                      fit: BoxFit.contain,
                                    ),
                                  )
                                : Image.file(
                                    File(widget.resultPath),
                                    key: ValueKey('res_${widget.resultPath}'),
                                    gaplessPlayback: true,
                                    fit: BoxFit.contain,
                                  ),
                        ],
                      ),
                    ),
                  ),
                ),
                if (_compareSplit && hasOrig && !_peekOriginal)
                  ValueListenableBuilder<double>(
                    valueListenable: _split,
                    builder: (context, splitVal, _) {
                      final x = vp.width * splitVal;
                      return Positioned(
                        left: (x - 18).clamp(0.0, vp.width - 36),
                        top: 0,
                        bottom: 0,
                        width: 36,
                        child: GestureDetector(
                          behavior: HitTestBehavior.opaque,
                          onHorizontalDragUpdate: (d) {
                            _split.value = (_split.value + d.delta.dx / vp.width).clamp(0.05, 0.95);
                          },
                          child: Stack(
                            alignment: Alignment.center,
                            children: [
                              Container(width: 2, color: cs.primary),
                              Container(
                                width: 28,
                                height: 28,
                                decoration: BoxDecoration(
                                  color: cs.primary,
                                  shape: BoxShape.circle,
                                  boxShadow: const [BoxShadow(color: Colors.black54, blurRadius: 6)],
                                ),
                                child: Icon(Icons.drag_handle_rounded, size: 16, color: cs.onPrimary),
                              ),
                            ],
                          ),
                        ),
                      );
                    },
                  ),
                Positioned(
                  left: 14,
                  bottom: 14,
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                    decoration: BoxDecoration(
                      color: Colors.black.withValues(alpha: 0.65),
                      borderRadius: BorderRadius.circular(999),
                    ),
                    child: Text(
                      _peekOriginal
                          ? 'ORIGINAL (Hold)'
                          : 'Pinch 1×–8× · Double-tap zoom${hasOrig ? ' · Hold for Original' : ''}',
                      style: const TextStyle(color: Colors.white, fontSize: 11, fontWeight: FontWeight.w600),
                    ),
                  ),
                ),
              ],
            );
          },
        ),
      ),
    );
  }
}
