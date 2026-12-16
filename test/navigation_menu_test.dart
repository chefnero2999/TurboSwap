import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/main.dart';
import 'package:turboswap/navigation_tabs.dart';
import 'package:turboswap/services/engine_bridge.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('saved navigation keys are ignored rather than crashing', () {
    // Older installs have these persisted. The shell no longer reads them, but the settings
    // model must still tolerate their presence so an upgrade does not lose onboarding state.
    final m = AppSettingsModel.fromMap({
      'sideMenuNavigation': false,
      'navigationMenuOrder': '1,0,2,3,4,5,6',
      'compactNavigationMenu': true,
    });
    expect(m.onboardingCompleted, isFalse);
    expect(AppSettingsModel.fromMap({}).compactNavigationMenu, isTrue);
    // Eight tabs now, because Lab was added. A seven-entry order is the stale one, and an
    // order with a duplicate index is still rejected.
    expect(AppTab.count, 8);
    expect(AppTab.parseMenuOrder('1,0,2,3,4,5,6,7'), [1, 0, 2, 3, 4, 5, 6, 7]);
    expect(AppTab.parseMenuOrder('0,0,2,3,4,5,6,7'), [0, 1, 2, 3, 4, 5, 6, 7]);
    expect(AppTab.parseMenuOrder('1,0,2,3,4,5,6'), [0, 1, 2, 3, 4, 5, 6, 7]);
  });
  test('launcher shortcuts open the tab they name', () {
    // res/xml/shortcuts.xml carries current AppTab indices: 0 Studio, 1 Video, 3 Gallery.
    // These used to be fed through the *legacy* six-tab remap, where 3 meant Models, so
    // "Open Vault" opened the Models Hub. A shortcut index is not a legacy index.
    expect(AppTab.fromShortcut(0), AppTab.studio);
    expect(AppTab.fromShortcut(1), AppTab.video);
    expect(AppTab.fromShortcut(3), AppTab.gallery);
    // Every tab the shell knows must be reachable from a shortcut, including the last two,
    // which native has silently dropped twice by keeping a stale upper bound.
    for (var i = 0; i < AppTab.count; i++) {
      expect(AppTab.fromShortcut(i), i);
    }
    expect(AppTab.fromShortcut(AppTab.count), isNull);
    expect(AppTab.fromShortcut(-1), isNull);
  });

  testWidgets('every tab keeps its own top inset with no shell header', (tester) async {
    // The side menu is gone, so there is no shell header consuming the status-bar inset.
    // Each page must therefore keep its own padding: stripping it collapsed page layouts
    // and dragged controls up over content.
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const engine = MethodChannel('com.neroturbo.swap/engine');
    const v2 = MethodChannel('com.neroturbo.swap/v2');
    const events = MethodChannel('com.neroturbo.swap/model_events');
    const videoEvents = MethodChannel('com.neroturbo.swap/video_events');
    messenger.setMockMethodCallHandler(engine, (call) async => switch (call.method) {
      'warmUp' => {'supported': true, 'settings': {'onboardingCompleted': true}, 'studio': {}},
      'getModelsStatus' => {'coreReady': true, 'models': []},
      'consumePendingLaunch' => <String, dynamic>{},
      'getVaultItems' => {'items': [], 'totalBytes': 0},
      _ => null,
    });
    messenger.setMockMethodCallHandler(v2, (_) async => <String, dynamic>{});
    messenger.setMockMethodCallHandler(events, (_) async => null);
    messenger.setMockMethodCallHandler(videoEvents, (_) async => null);
    addTearDown(() {
      for (final c in [engine, v2, events, videoEvents]) {
        messenger.setMockMethodCallHandler(c, null);
      }
    });
    tester.view.physicalSize = const Size(360, 800);
    tester.view.devicePixelRatio = 1;
    tester.view.padding = const FakeViewPadding(top: 24);
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPadding);
    await tester.pumpWidget(const TurboSwapApp());
    await tester.pumpAndSettle();

    // The bottom bar is the only navigation surface now, and nothing opens a drawer.
    expect(find.byType(NavigationBar), findsOneWidget);
    expect(find.byTooltip('Open menu'), findsNothing);
    expect(find.byType(Drawer), findsNothing);
    final root = tester.widgetList<Scaffold>(find.byType(Scaffold)).first;
    expect(root.drawer, isNull);

    for (final tab in [AppTab.studio, AppTab.video, AppTab.v2, AppTab.gallery, AppTab.models, AppTab.settings, AppTab.about]) {
      tester.widget<NavigationBar>(find.byType(NavigationBar)).onDestinationSelected!(tab);
      await tester.pumpAndSettle();
      // The real invariant, and the one the collapsed layout broke: no visible text may
      // start underneath the status bar. Pages are kept alive offscreen, so only the
      // on-screen copies are measured.
      final visibleText = find.byType(Text).hitTestable();
      if (visibleText.evaluate().isNotEmpty) {
        final tops = List.generate(visibleText.evaluate().length,
            (i) => tester.getTopLeft(visibleText.at(i)).dy);
        final highest = tops.reduce((a, b) => a < b ? a : b);
        expect(highest, greaterThanOrEqualTo(24.0),
            reason: 'tab $tab has content under the status bar');
      }
      expect(tester.takeException(), isNull, reason: 'tab $tab threw');
    }
  });

  testWidgets('a horizontal drag never changes tab - only the bar does', (tester) async {
    // Build 110c. The app has had two horizontal pagers on this axis; sections became tap-only
    // in 110 and the "it still swipes" report did not change, because the shell's PageView was
    // the one winning the gesture arena. This test drives the drag the owner actually performs
    // and asserts the tab does NOT move: if a third pager is ever introduced, or this physics
    // is reverted, it fails here instead of on the phone.
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const engine = MethodChannel('com.neroturbo.swap/engine');
    const v2 = MethodChannel('com.neroturbo.swap/v2');
    const events = MethodChannel('com.neroturbo.swap/model_events');
    const videoEvents = MethodChannel('com.neroturbo.swap/video_events');
    messenger.setMockMethodCallHandler(engine, (call) async => switch (call.method) {
      'warmUp' => {'supported': true, 'settings': {'onboardingCompleted': true}, 'studio': {}},
      'getModelsStatus' => {'coreReady': true, 'models': []},
      'consumePendingLaunch' => <String, dynamic>{},
      'getVaultItems' => {'items': [], 'totalBytes': 0},
      _ => null,
    });
    messenger.setMockMethodCallHandler(v2, (_) async => <String, dynamic>{});
    messenger.setMockMethodCallHandler(events, (_) async => null);
    messenger.setMockMethodCallHandler(videoEvents, (_) async => null);
    addTearDown(() {
      for (final c in [engine, v2, events, videoEvents]) {
        messenger.setMockMethodCallHandler(c, null);
      }
    });
    tester.view.physicalSize = const Size(400, 900);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    await tester.pumpWidget(const TurboSwapApp());
    await tester.pumpAndSettle();

    int currentIndex() =>
        tester.widget<NavigationBar>(find.byType(NavigationBar)).selectedIndex;

    expect(currentIndex(), AppTab.studio);
    final pages = find.byKey(const ValueKey('navigation-pages'));
    expect(pages, findsOneWidget);

    // Left-swipe, the gesture that used to jump to the next tab...
    await tester.drag(pages, const Offset(-320, 0), warnIfMissed: false);
    await tester.pumpAndSettle();
    expect(currentIndex(), AppTab.studio, reason: 'a left drag left the tab');

    // ...and a right-swipe at the first tab, which used to bounce.
    await tester.drag(pages, const Offset(320, 0), warnIfMissed: false);
    await tester.pumpAndSettle();
    expect(currentIndex(), AppTab.studio, reason: 'a right drag left the tab');

    // The bar must still work, or "tap-only" would mean "stuck".
    tester.widget<NavigationBar>(find.byType(NavigationBar)).onDestinationSelected!(AppTab.video);
    await tester.pumpAndSettle();
    expect(currentIndex(), AppTab.video);

    // And a drag on a page that is actually a sectioned workspace must not move either.
    await tester.drag(pages, const Offset(-320, 0), warnIfMissed: false);
    await tester.pumpAndSettle();
    expect(currentIndex(), AppTab.video, reason: 'a drag moved away from the Video tab');
  });
}
