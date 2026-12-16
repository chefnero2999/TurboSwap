import 'package:flutter_test/flutter_test.dart';

import 'package:material_ui/material_ui.dart';
import 'package:turboswap/screens/settings_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';

/// Settings was fifteen collapsible cards in source order: appearance, then fonts, then the
/// neural pipeline, then export codecs, then studio defaults, then the *video engine* defaults -
/// so the two engine sections were separated by two unrelated ones, and "Diagnostics" was last
/// only because it was written last.
///
/// These tests pin the reading order and the group index. They deliberately do not assert
/// anything about the inside of a section: a group index that changes what a section stores
/// would reset the owner's tuning, which is the one thing a layout pass must never do.
void main() {
  Future<void> mount(WidgetTester t) async {
    t.view.physicalSize = const Size(380, 900);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);

    await t.pumpWidget(
      MaterialApp(
        home: SettingsScreen(
          settings: const AppSettingsModel(),
          models: const ModelsSnapshot(
            coreReady: false,
            mirrorUrl: '',
            totalInstalledBytes: 0,
            models: [],
          ),
          dynamicSeed: null,
          onUpdateSettings: (_) async {},
          onOpenOnboarding: () {},
          onRefreshModels: () {},
        ),
      ),
    );
    await t.pumpAndSettle();
  }

  /// Section headers, in the order they appear in the scroll.
  List<String> sectionOrder(WidgetTester t) {
    const titles = [
      'Appearance & Theme',
      'Fonts',
      'Neural Pipeline & Performance',
      'Video Engine Defaults',
      'Photo & Video Export Codecs',
      'Default Studio Parameters',
      'Vault Privacy & Security',
      'Storage & Setup',
      'Diagnostics & Bug Reporting',
    ];
    final found = <(double, String)>[];
    for (final title in titles) {
      final f = find.text(title, skipOffstage: false);
      if (f.evaluate().isEmpty) continue;
      found.add((t.getTopLeft(f.first).dy, title));
    }
    found.sort((a, b) => a.$1.compareTo(b.$1));
    return [for (final e in found) e.$2];
  }

  testWidgets('the two engine sections sit together, not two apart', (t) async {
    await mount(t);
    final order = sectionOrder(t);

    final pipeline = order.indexOf('Neural Pipeline & Performance');
    final video = order.indexOf('Video Engine Defaults');
    expect(pipeline, isNonNegative);
    expect(video, isNonNegative);
    expect(
      video - pipeline,
      1,
      reason: 'the video engine defaults must follow the neural pipeline directly',
    );
  });

  testWidgets('the two output sections sit together', (t) async {
    await mount(t);
    final order = sectionOrder(t);
    final codecs = order.indexOf('Photo & Video Export Codecs');
    final studio = order.indexOf('Default Studio Parameters');
    expect(studio - codecs, 1);
  });

  testWidgets('the group index names all five groups and hides on search', (
    t,
  ) async {
    await mount(t);

    // Five groups, each one chip, each keyed so it can be found and tapped.
    for (final g in [
      'lookAndFeel',
      'engine',
      'output',
      'security',
      'housekeeping',
    ]) {
      expect(
        find.byKey(ValueKey('settings-group-$g')),
        findsOneWidget,
        reason: 'the index must offer the "$g" group',
      );
    }

    // A search has already narrowed the list; an index over three results is noise.
    await t.enterText(find.byType(TextField), 'jpeg');
    await t.pumpAndSettle();
    expect(find.byKey(const ValueKey('settings-group-engine')), findsNothing);
  });

  testWidgets('tapping a group scrolls its first section to the top', (
    t,
  ) async {
    await mount(t);

    // Scroll to the bottom first, so a no-op jump cannot pass by accident.
    await t.drag(find.byType(ListView).last, const Offset(0, -4000));
    await t.pumpAndSettle();
    final before = t.getTopLeft(
      find.text('Diagnostics & Bug Reporting', skipOffstage: false).first,
    );

    await t.tap(find.byKey(const ValueKey('settings-group-engine')));
    await t.pumpAndSettle();

    final after = t.getTopLeft(
      find.text('Neural Pipeline & Performance', skipOffstage: false).first,
    );
    // Its first section is now near the top of the viewport, above where it was.
    expect(after.dy, lessThan(200));
    expect(
      before.dy,
      isNot(equals(after.dy)),
      reason: 'the jump must actually move the list',
    );
  });

  testWidgets('adjacent section cards are separated by a real gap', (t) async {
    // Owner report: "the old bug is back, I want space between these two". Storage & Setup and
    // Diagnostics & Bug Reporting were the only adjacent pair with no spacer, so they read as
    // one card with two headers. Asserted as a measurement, not as the presence of a SizedBox,
    // because a spacer of the wrong size is the same bug at a smaller scale.
    await mount(t);
    // The list builds lazily, so the last two sections do not exist until they are scrolled to.
    final pos = t.state<ScrollableState>(find.byType(Scrollable).last).position;
    pos.jumpTo(pos.maxScrollExtent);
    await t.pumpAndSettle();

    final storage = t.getRect(find.text('Storage & Setup').first);
    final diagnostics = t.getRect(find.text('Diagnostics & Bug Reporting').first);
    // These are collapsed headers, so the distance between their tops is one collapsed card
    // (116 px measured) plus whatever separates the two. With no spacer that reads 116 and the
    // two cards touch; with the 16 px spacer every other pair uses, it reads 132. The assertion
    // is "more than a bare card", not a magic number.
    expect(
      diagnostics.top - storage.top,
      greaterThan(125),
      reason: 'the two housekeeping cards must not sit flush against each other',
    );
  });
}
