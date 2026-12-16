import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:turboswap/screens/models_hub_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('Models Hub imports V2 archive using picker channel', (
    tester,
  ) async {
    const channel = MethodChannel('com.neroturbo.swap/v2');
    final calls = <String>[];
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if (call.method == 'modelStatus') {
        return {'installed': false, 'total': 292400134, 'bytes': 0};
      }
      if (call.method == 'importModelArchive') return {'ok': true};
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    await tester.pumpWidget(
      MaterialApp(
        home: ModelsHubScreen(
          snapshot: const ModelsSnapshot(
            coreReady: false,
            mirrorUrl: '',
            totalInstalledBytes: 0,
            models: [],
          ),
          settings: const AppSettingsModel(),
          onRefresh: () {},
          onUpdateSettings: (_) async {},
        ),
      ),
    );
    await tester.pumpAndSettle();
    // V2 is import-only now: the download button is gone on purpose, and a build that brings
    // it back would re-introduce redistribution of weights whose rights are unverified.
    expect(find.text('Download V2 models'), findsNothing);
    expect(find.textContaining('does not host the V2 models'), findsOneWidget);
    await tester.tap(find.text('Import V2 ZIP'));
    await tester.pumpAndSettle();
    expect(calls, contains('importModelArchive'));
    expect(find.text('V2 models installed and verified.'), findsOneWidget);
  });
  testWidgets('storage overview uses only aggregate counts', (tester) async {
    const engine = MethodChannel('com.neroturbo.swap/engine');
    const v2 = MethodChannel('com.neroturbo.swap/v2');
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(
      engine,
      (call) async => call.method == 'storageOverview'
          ? {
              'galleryBytes': 1048576,
              'modelBytes': 2097152,
              'v2ModelBytes': 3145728,
            }
          : null,
    );
    messenger.setMockMethodCallHandler(v2, (_) async => <String, dynamic>{});
    addTearDown(() {
      messenger.setMockMethodCallHandler(engine, null);
      messenger.setMockMethodCallHandler(v2, null);
    });
    await tester.pumpWidget(
      MaterialApp(
        home: ModelsHubScreen(
          snapshot: const ModelsSnapshot(
            coreReady: false,
            mirrorUrl: '',
            totalInstalledBytes: 0,
            models: [],
          ),
          settings: const AppSettingsModel(),
          onRefresh: () {},
          onUpdateSettings: (_) async {},
        ),
      ),
    );
    await tester.pumpAndSettle();
    // The V2 card grew a snapshot button, so the storage overview is now below the fold on
    // the default test surface. Scroll to it rather than asserting it is initially visible.
    await tester.scrollUntilVisible(
      find.text('App Gallery: 1.0 MB'),
      200,
      scrollable: find.byType(Scrollable).first,
    );
    await tester.pumpAndSettle();
    expect(find.text('App Gallery: 1.0 MB'), findsOneWidget);
    await tester.scrollUntilVisible(
      find.textContaining('Nothing is deleted'),
      200,
      scrollable: find.byType(Scrollable).first,
    );
    await tester.pumpAndSettle();
    expect(find.text('Original engine model folder: 2.0 MB'), findsOneWidget);
    expect(find.text('V2 model folder: 3.0 MB'), findsOneWidget);
    expect(find.textContaining('Nothing is deleted'), findsOneWidget);
  });
  testWidgets('model download policy controls wrap on a narrow screen', (
    tester,
  ) async {
    const channel = MethodChannel('com.neroturbo.swap/v2');
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(
      channel,
      (call) async => call.method == 'modelStatus'
          ? {'installed': false, 'total': 0, 'bytes': 0}
          : null,
    );
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    await tester.binding.setSurfaceSize(const Size(320, 800));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    final updates = <Map<String, dynamic>>[];
    await tester.pumpWidget(
      MaterialApp(
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context)
              .copyWith(textScaler: const TextScaler.linear(1.25)),
          child: child!,
        ),
        home: ModelsHubScreen(
          snapshot: const ModelsSnapshot(
            coreReady: true,
            mirrorUrl: '',
            totalInstalledBytes: 0,
            models: [],
          ),
          settings: const AppSettingsModel(),
          onRefresh: () {},
          onUpdateSettings: (v) async {
            updates.add(v);
          },
        ),
      ),
    );
    await tester.pumpAndSettle();
    await tester.scrollUntilVisible(find.text('Strict Offline'), 150);
    await tester.pumpAndSettle();
    expect(find.text('Wi-Fi Only Downloads'), findsOneWidget);
    expect(find.text('Strict Offline'), findsOneWidget);
    await tester.tap(find.text('Strict Offline'));
    await tester.pumpAndSettle();
    expect(updates.single, {'strictOfflineMode': true});
    expect(tester.takeException(), isNull);
  });

  testWidgets(
    'foreground model download requires consent and is managed in Models Hub',
    (tester) async {
      const channel = MethodChannel('com.neroturbo.swap/v2');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      var installed = false;
      final calls = <String>[];
      const engine = MethodChannel('com.neroturbo.swap/engine');
      messenger.setMockMethodCallHandler(
        engine,
        (_) async => <String, dynamic>{},
      );
      addTearDown(() => messenger.setMockMethodCallHandler(engine, null));
      messenger.setMockMethodCallHandler(channel, (call) async {
        calls.add(call.method);
        if (call.method == 'modelStatus') {
          return {'installed': true, 'protectionPresent': installed};
        }
        if (call.method == 'downloadProtectionModel') {
          installed = true;
          return {'ok': true};
        }
        if (call.method == 'deleteProtectionModel') {
          installed = false;
          return {'ok': true};
        }
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      await tester.pumpWidget(
        MaterialApp(
          home: ModelsHubScreen(
            snapshot: const ModelsSnapshot(
              coreReady: true,
              mirrorUrl: '',
              totalInstalledBytes: 0,
              models: [],
            ),
            settings: const AppSettingsModel(),
            onRefresh: () {},
            onUpdateSettings: (_) async {},
          ),
        ),
      );
      await tester.pumpAndSettle();
      // The page grew a readiness card at the top in 1.1.0.30, so the export card is further
      // down than it was. ensureVisible alone leaves the button behind the pinned navigation
      // bar, and the tap lands on the bar instead - which is a test-harness problem, not an app
      // one. Scrolling the list to its end first puts the button where a thumb would find it.
      await tester.dragUntilVisible(
        find.text('Download foreground model'),
        find.byType(ListView).first,
        const Offset(0, -200),
      );
      await tester.ensureVisible(find.text('Download foreground model'));
      // Its centre is at y=650 in a 600 px test viewport, i.e. below the fold: the tap was
      // landing on the navigation bar. Centre the button in the viewport before tapping - this
      // is the harness catching up with a page that got one card taller.
      tester.view.physicalSize = const Size(400, 900);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      await tester.pumpAndSettle();
      await tester.dragUntilVisible(
        find.text('Download foreground model'),
        find.byType(ListView).first,
        const Offset(0, -200),
      );
      await tester.tap(find.text('Download foreground model'));
      await tester.pumpAndSettle();
      expect(find.text('Download foreground model?'), findsOneWidget);
      await tester.tap(find.text('Cancel').last);
      await tester.pumpAndSettle();
      expect(calls, isNot(contains('downloadProtectionModel')));
      await tester.tap(find.text('Download foreground model'));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Download').last);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 500));
      expect(calls, contains('downloadProtectionModel'));
      await tester.pump(const Duration(seconds: 2));
      await tester.ensureVisible(find.text('Remove foreground model'));
      await tester.tap(find.text('Remove foreground model'));
      await tester.pump(const Duration(milliseconds: 500));
      await tester.tap(find.text('Remove').last);
      await tester.pumpAndSettle();
      expect(calls, contains('deleteProtectionModel'));
      expect(installed, false);
    },
  );
  testWidgets('foreground model import uses the V2 file picker', (
    tester,
  ) async {
    const channel = MethodChannel('com.neroturbo.swap/v2');
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final calls = <String>[];
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      if (call.method == 'modelStatus') return {'protectionPresent': false};
      if (call.method == 'importProtectionModel') return {'ok': true};
      return null;
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    await tester.pumpWidget(
      MaterialApp(
        home: ModelsHubScreen(
          snapshot: const ModelsSnapshot(
            coreReady: true,
            mirrorUrl: '',
            totalInstalledBytes: 0,
            models: [],
          ),
          settings: const AppSettingsModel(),
          onRefresh: () {},
          onUpdateSettings: (_) async {},
        ),
      ),
    );
    await tester.pumpAndSettle();
    // Same harness catch-up as the download test: the readiness card at the top of the page
    // pushed the export card below the fold, so the tap needs a bigger viewport and a real
    // scroll rather than ensureVisible's minimal nudge.
    tester.view.physicalSize = const Size(400, 1400);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpAndSettle();
    await tester.dragUntilVisible(
      find.text('Import foreground model'),
      find.byType(ListView).first,
      const Offset(0, -200),
    );
    // dragUntilVisible stops as soon as any part of the target is on screen, and one of those
    // stops left the button 58 px below the bottom edge. A bigger viewport removes the guessing:
    // 400x1400 fits the whole page, including the card the button lives in.
    tester.view.physicalSize = const Size(400, 1400);
    await tester.pumpAndSettle();
    await tester.dragUntilVisible(
      find.text('Import foreground model'),
      find.byType(ListView).first,
      const Offset(0, -120),
    );
    await tester.tap(find.text('Import foreground model'));
    await tester.pumpAndSettle();
    expect(calls, contains('importProtectionModel'));
  });
}
