import 'dart:io';
import 'dart:typed_data';

import 'package:material_ui/material_ui.dart';

import 'inline_video_player.dart';

/// A plain side-by-side before/after viewer: two equal panes, one divider, no gestures.
///
/// This is deliberately the original preview. An earlier revision added pinch-zoom, double-tap
/// zoom, pan and a reset button on the theory that close inspection needed it. In practice the
/// preview is for judging a swap at a glance, and the gesture layer cost more than it gave:
/// a stray pinch left playback zoomed with no obvious way back, and every zoom state had to be
/// reasoned about on two tabs. The picture is now fixed and fitted, exactly as it was before.
///
/// The contract stays narrow so it cannot drift again:
///
///  * Both panes are the same size. Always. A Row of two Expanded children cannot disagree.
///  * Both panes use [BoxFit.contain] against that same size, so the picture inside each pane
///    has identical scale and identical letterboxing. A feature is on the same screen row in both.
///  * The divider is a fixed, painted line - not a wipe. A wipe moving during playback is
///    another thing that looks like flicker.
class SideBySideViewer extends StatefulWidget {
  /// Left pane ("before"). A file path, or a raw image for an in-memory preview.
  final String? beforePath;
  /// Build 115: a real player for the before pane.
  ///
  /// Every pane used to be Image.file, so the "Before" side was handed a still thumbnail and the
  /// "Rendering" side the last published JPEG. Both are photographs by construction: the pane
  /// could never move, no matter how the engine behaved. That is the frozen preview, and it was
  /// architectural, not a race. When this is set the left pane is an actual VideoView playing the
  /// source clip, seeked to the render position.
  final String? beforeVideoSource;
  /// Start of the trimmed range, so the player shows the same moment the renderer is on.
  final int beforeVideoStartMs;
  /// Before | After | Side by side.
  ///
  /// Build 117. The split used to be unconditional, so the Video tab always showed two pictures -
  /// the thing the owner asked to be removed, twice, and drew on screenshots. It now follows V2:
  /// before a render there is only the clip, during a render the live pair is shown, and after it
  /// the caller decides.
  final String previewMode;
  final Uint8List? beforeBytes;
  /// Right pane ("after").
  final String? afterPath;
  final Uint8List? afterBytes;

  /// Build 119: each image is ONE HALF of a frame that has already been split.
  ///
  /// The engine's live preview used to hand over a single stitched picture (before on the left,
  /// rendered on the right, green line down the middle) and the Video tab drew that whole picture
  /// as the *after* pane. The screen then showed three pictures' worth of content in two slots -
  /// a live before beside a still that also contained a before - and every real picture was a
  /// quarter of the screen wide. That is the crowded preview the owner circled.
  ///
  /// With this flag the two halves are shown as the two panes, each at full pane width, with the
  /// viewer drawing the divider itself. Nothing is duplicated and nothing is shrunk twice.
  final bool panesAreFramedHalves;

  /// Labels, drawn top-left of each pane. Short: these sit over the picture.
  final String beforeLabel;
  final String afterLabel;

  /// Shown centred in the picture area when there is nothing to compare yet.
  final Widget? placeholder;

  /// Extra controls drawn over the bottom of the picture (transport, scrub, etc).
  final Widget? overlay;

  /// Called when the user taps the picture. The players use this for play/pause.
  final VoidCallback? onTap;

  /// Kept for source compatibility. Both panes are always drawn now, so this changes nothing;
  /// a pane that could disappear made the split change width mid-render.
  final bool showSinglePane;

  /// Height of the picture area. Null means "as tall as the parent allows".
  final double? height;

  /// True once both sides exist. Controls that need a comparison are hidden until then.
  final bool comparable;

  /// Build 121: bridge to the before-pane player so a caller can draw its own transport bar.
  final InlinePlayerController? playerController;

  const SideBySideViewer({
    super.key,
    this.beforePath,
    this.beforeVideoSource,
    this.beforeVideoStartMs = 0,
    this.previewMode = 'Side by side',
    this.beforeBytes,
    this.afterPath,
    this.afterBytes,
    this.panesAreFramedHalves = false,
    this.beforeLabel = 'Before',
    this.afterLabel = 'After',
    this.placeholder,
    this.overlay,
    this.onTap,
    this.showSinglePane = true,
    this.height,
    this.comparable = true,
    this.playerController,
  });

  @override
  State<SideBySideViewer> createState() => _SideBySideViewerState();
}

class _SideBySideViewerState extends State<SideBySideViewer> {
  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final mode = widget.previewMode;
    final showBefore = mode != 'After';
    // In "Before" mode there is nothing to compare against yet, so the clip gets the whole card.
    final split = mode == 'Side by side';
    final hasBefore = widget.beforePath != null || widget.beforeBytes != null ||
        widget.beforeVideoSource != null;
    final hasAfter = widget.afterPath != null || widget.afterBytes != null;
    final nothing = !hasBefore && !hasAfter;

    Widget pictureArea = DecoratedBox(
      decoration: BoxDecoration(color: Colors.black, borderRadius: BorderRadius.circular(14)),
      child: ClipRRect(
        borderRadius: BorderRadius.circular(14),
        child: nothing
            ? (widget.placeholder ?? const SizedBox.expand())
            : GestureDetector(
                behavior: HitTestBehavior.opaque,
                // Tap still drives play/pause for the players; that is the only gesture left.
                onTap: widget.onTap,
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  // Build 117: panes are drawn according to previewMode instead of always.
                  // One focused view gets the whole width; the split halves it exactly.
                  children: [
                    if (showBefore)
                      _pane(
                        context,
                        cs,
                        playerController: widget.playerController,
                        label: widget.beforeLabel,
                        path: widget.beforePath,
                        bytes: widget.beforeBytes,
                        hasContent: hasBefore,
                        videoSource: widget.beforeVideoSource,
                        videoStartMs: widget.beforeVideoStartMs,
                      ),
                    if (split) _splitLine(context, cs),
                    if (!showBefore || split)
                      _pane(
                        context,
                        cs,
                        label: widget.afterLabel,
                        path: widget.afterPath,
                        bytes: widget.afterBytes,
                        hasContent: hasAfter,
                      ),
                  ],
                ),
              ),
      ),
    );

    // The viewer is pinned under the tab's header and given a bounded height, so it should use
    // it: a fixed 16:10 frame inside a taller slot left black bars. A ratio is only the fallback
    // for the unbounded case - a scrolling parent - where an aspect ratio is the only way to size.
    //
    // The builder must close over a *final* local. A closure over the mutable `pictureArea`
    // captures the variable, not its value, so once the result was assigned back to it the
    // builder read itself and recursed until the layout stack overflowed.
    final Widget picture = pictureArea;
    pictureArea = widget.height != null
        ? SizedBox(height: widget.height, child: picture)
        : LayoutBuilder(
            builder: (context, constraints) => constraints.maxHeight.isFinite
                ? SizedBox.expand(child: picture)
                : AspectRatio(aspectRatio: 16 / 10, child: picture),
          );

    return Stack(
      fit: StackFit.passthrough,
      children: [
        pictureArea,
        if (widget.overlay != null)
          Positioned(left: 0, right: 0, bottom: 0, child: widget.overlay!),
      ],
    );
  }

  Widget _splitLine(BuildContext context, ColorScheme cs) {
    return SizedBox(
      width: 2,
      child: ColoredBox(color: Theme.of(context).dividerColor.withValues(alpha: 0.9)),
    );
  }

  Widget _pane(
    BuildContext context,
    ColorScheme cs, {
    required String label,
    required String? path,
    required Uint8List? bytes,
    required bool hasContent,
    InlinePlayerController? playerController,
    String? videoSource,
    int videoStartMs = 0,
  }) {
    // A single Expanded each, so a pane can never be wider than its twin.
    return Expanded(
      child: Stack(
        fit: StackFit.expand,
        children: [
          // The picture itself. BoxFit.contain against an identical box on both sides is what
          // makes the two panes directly comparable rather than merely adjacent.
          if (videoSource != null)
            // Real player, muted and looping, so both halves move together.
            InlineVideoPlayer(
              source: videoSource,
              trimStartMs: videoStartMs,
              loop: true,
              autoPlay: true,
              height: double.infinity,
              expandable: false,
              chromeless: true,
              controller: playerController,
            )
          else if (bytes != null)
            Image.memory(
              bytes,
              fit: widget.panesAreFramedHalves ? BoxFit.cover : BoxFit.contain,
              gaplessPlayback: true,
            )
          else if (path != null)
            Image.file(
              File(path),
              // A framed half is cropped to fill its pane. The half already has the source's
              // aspect ratio, so "cover" is the same picture, not a crop of one - whereas
              // "contain" inside half the width would letterbox it into a narrow strip.
              fit: widget.panesAreFramedHalves ? BoxFit.cover : BoxFit.contain,
              gaplessPlayback: true,
              errorBuilder: (_, __, ___) => _missing(cs),
            )
          else
            _missing(cs),
          Positioned(
            left: 6,
            top: 6,
            child: DecoratedBox(
              decoration: BoxDecoration(
                color: Colors.black.withValues(alpha: 0.66),
                borderRadius: BorderRadius.circular(5),
              ),
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                child: Text(label, style: const TextStyle(color: Colors.white, fontSize: 11)),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _missing(ColorScheme cs) => Center(
        child: Icon(Icons.hourglass_empty_rounded, size: 22, color: cs.onSurfaceVariant.withValues(alpha: 0.6)),
      );
}
