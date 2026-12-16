import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:turboswap/screens/settings_screen.dart';
import 'package:turboswap/services/engine_bridge.dart';
import 'package:turboswap/theme/app_theme.dart';

void main() {
  const models = ModelsSnapshot(
    coreReady: false,
    mirrorUrl: '',
    totalInstalledBytes: 0,
    models: [],
  );

  testWidgets(
    'sections are compact, searchable, and selecting a font updates settings',
    (tester) async {
      tester.view.physicalSize = const Size(360, 800);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      var settings = const AppSettingsModel();
      final patches = <Map<String, dynamic>>[];
      await tester.pumpWidget(
        StatefulBuilder(
          builder: (context, setState) {
            return MaterialApp(
              theme: AppTheme.buildTheme(
                isDark: true,
                accentId: settings.accentId,
                fontId: settings.fontId,
              ),
              home: SettingsScreen(
                settings: settings,
                models: models,
                dynamicSeed: null,
                onUpdateSettings: (patch) async {
                  patches.add(patch);
                  setState(() {
                    if (patch.containsKey('fontId')) {
                      settings = AppSettingsModel(
                        fontId: patch['fontId'] as String,
                      );
                    }
                  });
                },
                onOpenOnboarding: () {},
                onRefreshModels: () {},
              ),
            );
          },
        ),
      );
      expect(find.text('Fonts'), findsOneWidget);
      expect(find.text('Inter'), findsNothing);
      await tester.enterText(find.byType(TextField), 'font');
      await tester.pumpAndSettle();
      expect(find.text('Fonts'), findsOneWidget);
      expect(find.text('Appearance & Theme'), findsNothing);
      expect(find.text('Inter'), findsOneWidget);
      await tester.ensureVisible(find.text('Inter'));
      await tester.tap(find.text('Inter'));
      await tester.pumpAndSettle();
      expect(patches.last, {'fontId': 'inter'});
      expect(find.text('Inter · offline fonts'), findsOneWidget);
      expect(
        tester
            .widget<MaterialApp>(find.byType(MaterialApp))
            .theme!
            .textTheme
            .bodyMedium!
            .fontFamily,
        'Inter',
      );
      await tester.enterText(find.byType(TextField), 'does not exist');
      await tester.pumpAndSettle();
      expect(find.text('No settings match "does not exist"'), findsOneWidget);
      await tester.enterText(find.byType(TextField), '');
      await tester.pumpAndSettle();
      expect(find.text('Appearance & Theme'), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
  );

  testWidgets('setting sections render without overflow on a narrow phone', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(360, 800);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(
      MaterialApp(
        home: SettingsScreen(
          settings: const AppSettingsModel(),
          models: models,
          dynamicSeed: null,
          onUpdateSettings: (_) async {},
          onOpenOnboarding: () {},
          onRefreshModels: () {},
        ),
      ),
    );
    for (final query in [
      'appearance',
      'font',
      'pipeline',
      'codec',
      'studio',
      'keyframe',
      'diagnostics',
      'vault',
      'navigation',
      'storage',
    ]) {
      await tester.enterText(find.byType(TextField), query);
      await tester.pumpAndSettle();
      for (var i = 0; i < 5; i++) {
        await tester.drag(find.byType(ListView).first, const Offset(0, -450));
        await tester.pumpAndSettle();
      }
      expect(
        tester.takeException(),
        isNull,
        reason: 'Overflow while showing $query',
      );
    }
  });

  testWidgets('search reveals existing settings and preserves callbacks', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(360, 800);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final patches = <Map<String, dynamic>>[];
    await tester.pumpWidget(
      MaterialApp(
        home: SettingsScreen(
          settings: const AppSettingsModel(),
          models: models,
          dynamicSeed: null,
          onUpdateSettings: (patch) async => patches.add(patch),
          onOpenOnboarding: () {},
          onRefreshModels: () {},
        ),
      ),
    );
    // The side-menu option was removed with the feature itself; searching for it must
    // come back empty rather than surface a switch that no longer does anything.
    await tester.enterText(find.byType(TextField), 'side menu');
    await tester.pumpAndSettle();
    expect(find.text('Use side menu'), findsNothing);
    expect(patches, isEmpty);
    await tester.enterText(find.byType(TextField), 'PIN');
    await tester.pumpAndSettle();
    expect(find.text('Vault Passcode (PIN)'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
