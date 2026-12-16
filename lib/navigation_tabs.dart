/// Navigation indices are centralized to keep shortcuts and cross-tab actions correct.
abstract final class AppTab {
  static const studio = 0;
  static const video = 1;
  static const v2 = 2;
  static const gallery = 3;
  static const models = 4;
  static const settings = 5;
  static const lab = 6;
  static const about = 7;
  static const count = 8;

  static List<int> parseMenuOrder(String saved) {
    final values = saved.split(',').map(int.tryParse).toList();
    if (values.length != count || values.any((x) => x == null || x < 0 || x >= count) || values.toSet().length != count) {
      return List<int>.generate(count, (index) => index);
    }
    return values.cast<int>();
  }

  /// Shortcuts in `res/shortcuts.xml` carry *current* AppTab indices, so they are resolved
  /// here without the legacy remap below. Feeding them through [fromLegacyShortcut] sent
  /// "Open Vault" (3) to Models, because the old 6-tab layout had Gallery at 2.
  static int? fromShortcut(int index) =>
      (index >= 0 && index < count) ? index : null;

  /// Menu orders saved by older versions contain a stale index and an old entry count.
  /// Any saved order that does not describe exactly the current tabs is discarded in
  /// favour of the default, which is what [parseMenuOrder] already does.
  ///
  /// Launcher intents produced by older versions used these indices.
  static int? fromLegacyShortcut(int index) => switch (index) {
    0 => studio,
    1 => video,
    2 => gallery,
    3 => models,
    4 => settings,
    5 => about,
    _ => null,
  };
}
