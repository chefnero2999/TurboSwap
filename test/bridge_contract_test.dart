import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Contract tests between the Dart bridge and the Kotlin side.
///
/// These read both source trees as text. That is unusual for a unit test, and it is the point:
/// the three bugs found on 2026-12-06 — a vault lock that could never be switched on, a
/// shortcut that opened the wrong tab, and an unreachable licence viewer — were all "one side
/// spells it one way and the other side never agreed". Every test that mocks the channel
/// accepts any key, so none of them could catch it. These can.
void main() {
  final kotlin = Directory('android/app/src/main/java');

  String readAll(Directory d, String ext) => d
      .listSync(recursive: true)
      .whereType<File>()
      .where((f) => f.path.endsWith(ext))
      .map((f) => f.readAsStringSync())
      .join('\n');

  test('every MethodChannel call from Dart has a native branch', () {
    final bridge = File('lib/services/engine_bridge.dart').readAsStringSync();
    final calls = RegExp(
      r"invoke(?:Map|List)?Method\s*(?:<[^;]{0,60}?>)?\s*\(\s*'([a-zA-Z0-9_]+)'",
      dotAll: true,
    ).allMatches(bridge).map((m) => m.group(1)!).toSet();

    expect(calls, isNotEmpty, reason: 'No channel calls found — the regex broke.');

    final native = readAll(kotlin, '.kt');
    final missing = calls.where((c) => !native.contains('"$c"')).toList()..sort();
    expect(
      missing,
      isEmpty,
      reason: 'Dart invokes these but no Kotlin handler mentions them: $missing',
    );
  });

  test('every settings key the UI writes is handled by AppSettings.update', () {
    final settings = File('lib/screens/settings_screen.dart').readAsStringSync();
    final keys = RegExp(r"onUpdateSettings\(\{?\s*'([a-zA-Z0-9_]+)'")
        .allMatches(settings)
        .map((m) => m.group(1)!)
        .toSet();
    expect(keys, isNotEmpty);

    final appSettings =
        File('android/app/src/main/java/com/neroturbo/swap/engine/AppSettings.kt')
            .readAsStringSync();
    final handled = RegExp(r'patch\["([a-zA-Z0-9_]+)"\]')
        .allMatches(appSettings)
        .map((m) => m.group(1)!)
        .toSet();

    final dropped = keys.difference(handled).toList()..sort();
    expect(
      dropped,
      isEmpty,
      reason: 'These Settings switches write a key that native silently drops, so the '
          'switch looks on and does nothing: $dropped',
    );
  });

  test('every settings value Dart reads is published by native', () {
    final bridge = File('lib/services/engine_bridge.dart').readAsStringSync();
    final start = bridge.indexOf('factory AppSettingsModel.fromMap');
    expect(start, isNonNegative, reason: 'fromMap moved; update this test.');
    final body = bridge.substring(start, bridge.indexOf('\n  }', start));
    final reads = RegExp(r"m\['([a-zA-Z0-9_]+)'\]")
        .allMatches(body)
        .map((m) => m.group(1)!)
        .toSet();

    final appSettings =
        File('android/app/src/main/java/com/neroturbo/swap/engine/AppSettings.kt')
            .readAsStringSync();
    final published = RegExp(r'"([a-zA-Z0-9_]+)"\s+to\s')
        .allMatches(appSettings)
        .map((m) => m.group(1)!)
        .toSet();

    // Two fields are known-dead on purpose and are listed here so that a NEW dead field
    // still fails this test. Both are read by the Dart model and used by nothing on either
    // side: defaultBlurredPad and studioLastFilter were left behind when the editor panel
    // that owned them was cut. Wiring them up means writing a control that uses them first.
    const knownDead = {'defaultBlurredPad', 'studioLastFilter'};

    final orphaned =
        reads.difference(published).difference(knownDead).toList()..sort();
    expect(
      orphaned,
      isEmpty,
      reason: 'Dart reads these settings, but native never sends them, so they are always '
          'null/false in the UI: $orphaned',
    );
  });

  test('every font the app bundles has an OFL notice reachable from About', () {
    // 12 fonts ship and all 12 are SIL OFL-1.1, which requires the licence to travel with
    // the font. Before this test, three fonts had notices and five had none: the gap was
    // invisible because nothing compared the font folder to the licence folder.
    final fonts = Directory('assets/fonts')
        .listSync()
        .whereType<File>()
        .where((f) => f.path.toLowerCase().endsWith('.ttf'))
        .map((f) => f.uri.pathSegments.last)
        .toList();
    expect(fonts, isNotEmpty, reason: 'No fonts found — did the folder move?');

    // A font family is the filename up to the first dash or weight suffix.
    final families = <String>{};
    for (final f in fonts) {
      final stem = f.replaceAll(RegExp(r'\.ttf$', caseSensitive: false), '');
      final family = stem.split('-').first.toLowerCase();
      families.add(family);
    }

    final about = File('lib/screens/about_screen.dart').readAsStringSync();
    for (final family in families) {
      final licence = '$family-OFL.txt';
      expect(
        File('android/app/src/main/assets/licenses/$licence').existsSync(),
        isTrue,
        reason: 'Font family "$family" ships but assets/licenses/$licence is missing.',
      );
      expect(
        about.contains(licence),
        isTrue,
        reason: '$licence exists but About never offers it, so it cannot be read.',
      );
    }
  });

  test('every legal file About offers exists in the assets folder', () {
    final about = File('lib/screens/about_screen.dart').readAsStringSync();
    final offered = RegExp(r"\('([A-Za-z0-9._-]+\.txt)',\s*'")
        .allMatches(about)
        .map((m) => m.group(1)!)
        .toSet();
    expect(offered, isNotEmpty, reason: 'About no longer lists legal files; update this test.');

    for (final name in offered) {
      expect(
        File('android/app/src/main/assets/licenses/$name').existsSync(),
        isTrue,
        reason: 'About offers $name but it is not in assets/licenses/.',
      );
    }

    // Native must allow exactly what About offers. Both lists are an allowlist on purpose.
    final mainActivity = File(
      'android/app/src/main/java/com/neroturbo/swap/MainActivity.kt',
    ).readAsStringSync();
    for (final name in offered) {
      expect(
        mainActivity.contains('"$name"'),
        isTrue,
        reason: 'About offers $name but the native reader would reject it.',
      );
    }
  });
}
