import 'package:material_ui/material_ui.dart';

/// A scroll-free workspace: named sections, tap-only, all panels kept alive.
///
/// Why this exists, and why it is not `SectionedWorkspace`:
///
/// `SectionedWorkspace` (used by Studio) is a `PageView`. Both swap tabs hold native
/// `AndroidView` players - `V2VideoPlayer` and `InlineVideoPlayer` - and a `PageView` disposes
/// its off-screen children, which tears down the platform view behind each one. Switching a
/// section would then lose the playhead, the seek position, and sometimes the picture entirely.
/// Studio survives that because its preview is a bitmap in an `Image`, not a native surface.
///
/// `IndexedStack` keeps every panel mounted and only changes which one is painted, so a section
/// change costs one build and destroys nothing. The bar is tap-only by design: a swipeable page
/// switcher was shipped once and reverted at the owner's request (build 1.1.0.29c), so there is
/// no swipe gesture anywhere in this widget.
class SectionPanels extends StatefulWidget {
  const SectionPanels({
    super.key,
    required this.titles,
    required this.panels,
    this.initialIndex = 0,
    this.onChanged,
  }) : assert(titles.length == panels.length, 'one title per panel');

  final List<String> titles;
  final List<Widget> panels;
  final int initialIndex;
  final ValueChanged<int>? onChanged;

  @override
  State<SectionPanels> createState() => SectionPanelsState();
}

class SectionPanelsState extends State<SectionPanels> {
  late int _index = widget.initialIndex.clamp(0, widget.panels.isEmpty ? 0 : widget.panels.length - 1);

  int get index => _index;

  /// Lets a tab jump to a section without rebuilding itself (e.g. after a failed render,
  /// showing Status rather than leaving the user on a panel that no longer explains anything).
  void show(int i) {
    if (i < 0 || i >= widget.panels.length || i == _index) return;
    setState(() => _index = i);
    widget.onChanged?.call(i);
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    if (widget.panels.isEmpty) return const SizedBox.shrink();
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        // Compact and horizontally scrollable, so a narrow phone degrades to a swipe-scroll of
        // the *bar* rather than truncating a section name to nothing.
        SizedBox(
          height: 38,
          child: ListView.builder(
            scrollDirection: Axis.horizontal,
            physics: const BouncingScrollPhysics(),
            itemCount: widget.titles.length,
            itemBuilder: (context, i) {
              final selected = i == _index;
              return Padding(
                padding: EdgeInsets.only(left: i == 0 ? 0 : 4, right: 4),
                child: Center(
                  child: selected
                      ? FilledButton.tonal(
                          onPressed: () => show(i),
                          style: FilledButton.styleFrom(
                            visualDensity: VisualDensity.compact,
                            padding: const EdgeInsets.symmetric(horizontal: 14),
                          ),
                          child: Text(
                            widget.titles[i],
                            style: const TextStyle(fontSize: 12.6, fontWeight: FontWeight.w700),
                          ),
                        )
                      : TextButton(
                          onPressed: () => show(i),
                          style: TextButton.styleFrom(
                            visualDensity: VisualDensity.compact,
                            padding: const EdgeInsets.symmetric(horizontal: 14),
                            foregroundColor: cs.onSurfaceVariant,
                          ),
                          child: Text(
                            widget.titles[i],
                            style: const TextStyle(fontSize: 12.6, fontWeight: FontWeight.w500),
                          ),
                        ),
                ),
              );
            },
          ),
        ),
        const SizedBox(height: 2),
        // Every panel stays in the tree. Only the selected one is painted, so no stateful or
        // native child is ever disposed by a section change.
        Expanded(
          child: IndexedStack(
            index: _index,
            sizing: StackFit.expand,
            children: [
              for (final panel in widget.panels)
                SingleChildScrollView(
                  physics: const BouncingScrollPhysics(),
                  padding: const EdgeInsets.fromLTRB(0, 2, 0, 12),
                  child: panel,
                ),
            ],
          ),
        ),
      ],
    );
  }
}
