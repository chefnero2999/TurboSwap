import 'package:material_ui/material_ui.dart';

/// A pinned preview at the top and a small switcher for everything below it.
///
/// The problem this solves: both the Video and V2 tabs had grown into one long ListView of
/// roughly twenty stacked cards. Everything was reachable, nothing was findable, and the
/// picture you are actually working on scrolled away as soon as you looked for a control -
/// the "scroll forever and lose track" report. Collapsing cards would have kept the picture at
/// the top and still demanded a lot of scrolling to reach the last one.
///
/// So: the preview never scrolls, and the controls become a handful of short, named pages. The
/// pager is a [PageView] so the selected section is a real swipe, and a [TabBar] so it is also a
/// tap. Sections are provided in order by the caller, which is what keeps the two tabs looking
/// like the same app instead of two experiments.
class SectionedWorkspace extends StatefulWidget {
  /// Fixed at the top of the tab. Never scrolls.
  final Widget preview;

  /// Names shown in the switcher, one per child of [sections].
  final List<String> sectionTitles;

  /// One page per title. Each is its own scroll view, so a long section cannot drag the
  /// preview off screen.
  final List<Widget> sections;

  /// Below the pager, always visible: the primary action (Render, Save).
  final Widget? footer;

  /// Lets the tab lock horizontal swipes while a slider is being dragged, the same way the
  /// old crop sliders did, so a drag cannot turn into a page change.
  final void Function(bool locked)? onPageSwipeLockChanged;

  final ValueChanged<int>? onSectionChanged;

  const SectionedWorkspace({
    super.key,
    required this.preview,
    required this.sectionTitles,
    required this.sections,
    this.footer,
    this.onPageSwipeLockChanged,
    this.onSectionChanged,
  }) : assert(sectionTitles.length == sections.length, 'One title per section');

  @override
  State<SectionedWorkspace> createState() => SectionedWorkspaceState();
}

class SectionedWorkspaceState extends State<SectionedWorkspace>
    with TickerProviderStateMixin {
  late TabController _tabs = TabController(
    length: widget.sections.length,
    vsync: this,
  );
  late PageController _pages = PageController();
  bool _swipeLocked = false;
  int _index = 0;

  /// The section count can change under the same State: the V2 tab swaps between six video
  /// sections and three photo ones. A TabController is fixed-length, so it has to be rebuilt -
  /// reusing it threw "Controller's length property (6) does not match the number of tabs (3)"
  /// and left the switcher dead. Rebuilding needs a second ticker, which is why this is
  /// TickerProviderStateMixin and not the Single variant.
  @override
  void didUpdateWidget(covariant SectionedWorkspace oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.sections.length != widget.sections.length) {
      _tabs.dispose();
      _pages.dispose();
      _tabs = TabController(
        length: widget.sections.length,
        vsync: this,
        initialIndex: 0,
      );
      _pages = PageController();
      _index = 0;
    }
  }

  @override
  void dispose() {
    _tabs.dispose();
    _pages.dispose();
    super.dispose();
  }

  /// Lets a tab jump to a section, e.g. from a "Review" button after a render finishes.
  void showSection(int index) {
    if (index < 0 || index >= widget.sections.length) return;
    _tabs.animateTo(index);
    if (_pages.hasClients)
      _pages.animateToPage(
        index,
        duration: const Duration(milliseconds: 240),
        curve: Curves.easeOut,
      );
  }

  /// Kept for callers that used to lock the section swipe. Sections are tap-only now, so
  /// there is nothing to lock; the tab still reports its own locks.
  void lockSwipe(bool locked) {
    if (_swipeLocked == locked) return;
    widget.onPageSwipeLockChanged?.call(locked);
    setState(() => _swipeLocked = locked);
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    // Build 1.1.0.30g. This was a `Flexible(fit: loose)` at flex 1 opposite an `Expanded` at
    // flex 1. Flutter splits the column's spare height by flex, and a loose child that uses
    // less than its share does NOT give the remainder back: the preview asked for its natural
    // height, the body took its own half, and the unused half-share of the preview was left as
    // free space at the end of the column - which is the empty band the owner saw under the
    // footer. Measured at 360x740 with a 60 px preview: children ended at 470 and the tab went
    // on to 740, so 270 px of nothing sat below the pinned action.
    //
    // Now the preview is capped in proportion instead of being flex-weighted, so the body's
    // Expanded takes every pixel the preview does not use and the footer is always flush with
    // the bottom. Same cap behaviour (a tall preview scrolls inside its strip instead of
    // pushing the switcher off a 320 px screen), no flex leftovers.
    return LayoutBuilder(
      builder: (context, constraints) {
        final previewCap = constraints.maxHeight.isFinite
            ? constraints.maxHeight * 0.5
            : double.infinity;
        return Column(
          children: [
            ConstrainedBox(
              // 0.55 of the height: slightly more than the old half-share, because the old share
              // was being charged twice - once to the preview and once to the gap under the footer.
              constraints: BoxConstraints(maxHeight: previewCap),
              child: SingleChildScrollView(
                // A preview that is naturally taller than the space left (a live comparison plus its
                // controls on a 320 px screen) scrolls inside this strip instead of pushing the
                // switcher and footer off the bottom.
                physics: const ClampingScrollPhysics(),
                child: widget.preview,
              ),
            ),
            const SizedBox(height: 8),
            // Compact, scrollable so it degrades on a narrow phone instead of truncating names.
            SizedBox(
              height: 36,
              child: TabBar(
                controller: _tabs,
                isScrollable: true,
                tabAlignment: TabAlignment.start,
                dividerColor: Colors.transparent,
                labelPadding: const EdgeInsets.symmetric(horizontal: 12),
                labelStyle: const TextStyle(
                  fontSize: 12.6,
                  fontWeight: FontWeight.w700,
                ),
                unselectedLabelStyle: TextStyle(
                  fontSize: 12.6,
                  fontWeight: FontWeight.w500,
                  color: cs.onSurfaceVariant,
                ),
                onTap: (i) {
                  if (_pages.hasClients) {
                    _pages.animateToPage(
                      i,
                      duration: const Duration(milliseconds: 220),
                      curve: Curves.easeOut,
                    );
                  }
                },
                tabs: [
                  for (final t in widget.sectionTitles)
                    Tab(height: 34, text: t),
                ],
              ),
            ),
            // Build 1.1.0.30g. The owner's report: on a page with little on it, the tab read as
            // three broken regions - a mostly-black page body, then a lighter footer slab, then a
            // second empty band under it. The cause was tone, not space: the page body inherited the
            // scaffold's near-black while the footer painted `cs.surface` and the SafeArea under it
            // inherited the near-black again, so one continuous area was drawn as three.
            //
            // Now both are the same lifted panel tone and nothing draws a line between them, so the
            // page body and the footer read as one surface. The empty part of a short page is still
            // empty - 30e and 30f are what fill it - but it is empty inside a panel instead of a
            // hole. No padding, no sizes and no scroll behaviour changed: this is paint only, which
            // is what keeps the three tabs that share this widget from moving.
            Expanded(
              child: ColoredBox(
                key: const ValueKey('workspace-body'),
                color: cs.surfaceContainerLow,
                child: PageView(
                  controller: _pages,
                  // Sections change by TAP only, never by swipe.
                  //
                  // The app's own tab pager also lives on this axis. With both of them swipeable, a
                  // horizontal drag was claimed by whichever pager won the gesture arena that time,
                  // so the same gesture sometimes changed section and sometimes left the tab - which
                  // is the dizziness, and it stole the pinch gesture too. One axis, one pager.
                  physics: const NeverScrollableScrollPhysics(),
                  onPageChanged: (i) {
                    _tabs.animateTo(i);
                    setState(() => _index = i);
                    widget.onSectionChanged?.call(i);
                  },
                  children: [
                    for (var i = 0; i < widget.sections.length; i++)
                      // keepAlive so a section's own scroll position and half-filled fields survive a
                      // page change. Losing a scroll position on every swipe is the same complaint
                      // in a smaller form.
                      _KeepAlive(child: widget.sections[i]),
                  ],
                ),
              ),
            ),
            if (widget.footer != null)
              // Same panel tone as the page body, and the SafeArea inset is now inside it rather
              // than below it as its own band.
              ColoredBox(
                key: const ValueKey('workspace-footer'),
                color: cs.surfaceContainerLow,
                child: SafeArea(
                  top: false,
                  child: Padding(
                    padding: const EdgeInsets.fromLTRB(12, 8, 12, 8),
                    child: widget.footer!,
                  ),
                ),
              ),
          ],
        );
      },
    );
  }

  /// Exposed for a tab that wants to know where the user is without rebuilding.
  int get sectionIndex => _index;
}

class _KeepAlive extends StatefulWidget {
  final Widget child;
  const _KeepAlive({required this.child});
  @override
  State<_KeepAlive> createState() => _KeepAliveState();
}

class _KeepAliveState extends State<_KeepAlive>
    with AutomaticKeepAliveClientMixin {
  @override
  bool get wantKeepAlive => true;
  @override
  Widget build(BuildContext context) {
    super.build(context);
    return widget.child;
  }
}
