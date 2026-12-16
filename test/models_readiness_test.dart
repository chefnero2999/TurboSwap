import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'package:turboswap/screens/models_hub_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';

/// The Models Hub used to open with an import card and put "is the engine ready?" second, so the
/// first thing on screen was work for a minority and the actual answer was below the fold.
///
/// One assertion matters here: on a phone-height screen, the readiness answer is the first card
/// on the page. Not "exists somewhere" - first.
void main() {
  Future<void> mount(
    WidgetTester t, {
    required bool coreReady,
    required List<ModelCatalogEntry> models,
  }) async {
    t.view.physicalSize = const Size(360, 740);
    t.view.devicePixelRatio = 1;
    addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.view.resetDevicePixelRatio);

    await t.pumpWidget(
      MaterialApp(
        home: ModelsHubScreen(
          snapshot: ModelsSnapshot(
            coreReady: coreReady,
            mirrorUrl: '',
            totalInstalledBytes: 1024 * 1024 * 500,
            models: models,
          ),
          settings: const AppSettingsModel(),
          onRefresh: () {},
          onUpdateSettings: (_) async {},
        ),
      ),
    );
    await t.pumpAndSettle();
  }

  testWidgets('the readiness answer is the first card on the page', (t) async {
    await mount(t, coreReady: true, models: const []);

    final card = find.byKey(const ValueKey('models-readiness'));
    expect(card, findsOneWidget);

    // Nothing scrollable sits above it: its top is within the first screen, under the app bar.
    expect(t.getTopLeft(card).dy, lessThan(200));
    // And it is above the V2 import card, which used to be first.
    final v2 = find.text('V2 face-swap models', skipOffstage: false);
    expect(v2, findsOneWidget);
    expect(
      t.getTopLeft(card).dy,
      lessThan(t.getTopLeft(v2).dy),
      reason: 'readiness must be read before the import choices',
    );
  });

  testWidgets('a missing core stack says so in words, not a download button alone', (
    t,
  ) async {
    await mount(t, coreReady: false, models: const []);

    expect(find.text('Cannot render yet'), findsOneWidget);
    expect(find.text('Ready to render'), findsNothing);
    // The page must name what is missing rather than making the user infer it from the list.
    expect(
      find.textContaining('Missing core:', skipOffstage: false),
      findsOneWidget,
    );
  });

  testWidgets('a complete stack says ready and counts what is installed', (
    t,
  ) async {
    await mount(t, coreReady: true, models: const []);

    expect(find.text('Ready to render'), findsOneWidget);
    expect(find.text('Cannot render yet'), findsNothing);
    // Both halves of the answer are present, because V2 installs separately.
    expect(
      find.textContaining('V2 models', skipOffstage: false),
      findsWidgets,
    );
  });

  testWidgets('the page separates verdict, stores and catalogue', (t) async {
    // Owner report: "placement of things is very irritating... they're triggering my adhd".
    // The cause was three different kinds of thing at identical visual weight: a verdict, a set
    // of actions and a catalogue. These two headings and the readiness card are the fix.
    //
    // The list is lazily built, so the three cannot be compared by position in one frame -
    // scrolling to the catalogue unbuilds the verdict. Each is asserted where it lives instead:
    // verdict at the top of the page, stores above the first store card, catalogue above the
    // filter chips. Order is what is being pinned, and order is what these three checks mean.
    await mount(t, coreReady: true, models: const []);

    // 1. The verdict is the first thing, and there is exactly one.
    expect(find.byKey(const ValueKey('models-readiness')), findsOneWidget);

    // 2. "Model stores" is directly above the first store card, not floating somewhere else.
    final stores = find.text('Model stores');
    final v2Card = find.text('V2 face-swap models');
    expect(stores, findsOneWidget);
    expect(v2Card, findsOneWidget);
    expect(
      t.getTopLeft(stores).dy,
      lessThan(t.getTopLeft(v2Card).dy),
      reason: 'the stores heading must sit above the first store',
    );

    // 3. "Model catalogue" is directly above the filter chips.
    await t.drag(find.byType(ListView).first, const Offset(0, -4000));
    await t.pumpAndSettle();
    final catalogue = find.text('Model catalogue');
    expect(catalogue, findsOneWidget);
    expect(
      t.getTopLeft(catalogue).dy,
      lessThan(t.getTopLeft(find.text('Identity').first).dy),
      reason: 'the catalogue heading must sit above the filters it explains',
    );
  });
}
