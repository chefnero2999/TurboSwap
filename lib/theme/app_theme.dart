import 'package:material_ui/material_ui.dart';

class AccentOption {
  final String id;
  final String label;
  final Color color;

  const AccentOption(this.id, this.label, this.color);
}

class FontOption {
  final String id;
  final String label;
  final String fontFamily;
  final String tagline;

  const FontOption(this.id, this.label, this.fontFamily, this.tagline);
}

class AppTheme {
  static const Color obsidianBg = Color(0xFF090C12);
  static const Color obsidianSurface = Color(0xFF121824);
  static const Color obsidianSurfaceHigh = Color(0xFF1A2233);

  static const List<AccentOption> accents = [
    AccentOption('cyberTeal', 'Cyber Teal', Color(0xFF14B8A6)),
    AccentOption('electricCyan', 'Electric Cyan', Color(0xFF0EA5E9)),
    AccentOption('neonViolet', 'Neon Violet', Color(0xFF8B5CF6)),
    AccentOption('amberPulse', 'Amber Pulse', Color(0xFFF59E0B)),
    AccentOption('roseCoral', 'Rose Coral', Color(0xFFF43F5E)),
    AccentOption('dynamic', 'Material You', Color(0xFF2DD4BF)),
  ];

  static const List<FontOption> fonts = [
    FontOption('plusJakarta', 'Plus Jakarta Sans', 'PlusJakartaSans', 'Modern geometric studio UI'),
    FontOption('poppins', 'Poppins', 'Poppins', 'Rounded & clean editorial'),
    FontOption('spaceGrotesk', 'Space Grotesk', 'SpaceGrotesk', 'Sharp technical display'),
    FontOption('outfit', 'Outfit', 'Outfit', 'Sleek minimalist grotesque'),
    FontOption('jetbrainsMono', 'JetBrains Mono', 'JetBrainsMono', 'Developer monospace'),
  ];

  static Color resolveSeedColor(String accentId, Color? dynamicSeed) {
    if (accentId == 'dynamic' && dynamicSeed != null) {
      return dynamicSeed;
    }
    return accents.firstWhere(
      (a) => a.id == accentId,
      orElse: () => accents.first,
    ).color;
  }

  static String resolveFontFamily(String fontId) {
    return fonts.firstWhere(
      (f) => f.id == fontId,
      orElse: () => fonts.first,
    ).fontFamily;
  }

  static ThemeData buildTheme({
    required bool isDark,
    required String accentId,
    required String fontId,
    Color? dynamicSeed,
  }) {
    final seed = resolveSeedColor(accentId, dynamicSeed);
    final fontFamily = resolveFontFamily(fontId);

    final ColorScheme baseScheme = ColorScheme.fromSeed(
      seedColor: seed,
      brightness: isDark ? Brightness.dark : Brightness.light,
    );

    final ColorScheme scheme = isDark
        ? baseScheme.copyWith(
            primary: seed,
            surface: obsidianSurface,
            surfaceContainerLowest: obsidianBg,
            surfaceContainerLow: const Color(0xFF0E131D),
            surfaceContainer: obsidianSurface,
            surfaceContainerHigh: obsidianSurfaceHigh,
            surfaceContainerHighest: const Color(0xFF232E44),
            outlineVariant: const Color(0xFF253045),
          )
        : baseScheme.copyWith(
            primary: seed,
            surface: const Color(0xFFF8FAFC),
            surfaceContainerLowest: const Color(0xFFFFFFFF),
            surfaceContainerLow: const Color(0xFFF1F5F9),
            surfaceContainer: const Color(0xFFFFFFFF),
            surfaceContainerHigh: const Color(0xFFE9EFF6),
            surfaceContainerHighest: const Color(0xFFE2E8F0),
            outlineVariant: const Color(0xFFD5DFEC),
          );

    return ThemeData(
      useMaterial3: true,
      fontFamily: fontFamily,
      colorScheme: scheme,
      scaffoldBackgroundColor: isDark ? obsidianBg : const Color(0xFFF4F7FB),
      appBarTheme: AppBarTheme(
        backgroundColor: Colors.transparent,
        elevation: 0,
        scrolledUnderElevation: 0,
        centerTitle: false,
        titleTextStyle: TextStyle(
          fontFamily: fontFamily,
          color: scheme.onSurface,
          fontSize: 20,
          fontWeight: FontWeight.w800,
          letterSpacing: -0.3,
        ),
      ),
      cardTheme: CardThemeData(
        color: scheme.surfaceContainer,
        elevation: 0,
        margin: EdgeInsets.zero,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(18),
          side: BorderSide(color: scheme.outlineVariant.withValues(alpha: 0.7)),
        ),
      ),
      navigationBarTheme: NavigationBarThemeData(
        height: 66,
        backgroundColor: isDark ? const Color(0xFF0E131D) : Colors.white,
        indicatorColor: scheme.primary.withValues(alpha: isDark ? 0.22 : 0.16),
        labelTextStyle: WidgetStateProperty.resolveWith((states) {
          final selected = states.contains(WidgetState.selected);
          return TextStyle(
            fontFamily: fontFamily,
            fontSize: 10.8,
            overflow: TextOverflow.ellipsis,
            fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
            color: selected ? scheme.primary : scheme.onSurfaceVariant,
          );
        }),
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
          textStyle: TextStyle(
            fontFamily: fontFamily,
            fontWeight: FontWeight.w700,
            fontSize: 14,
          ),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
          textStyle: TextStyle(
            fontFamily: fontFamily,
            fontWeight: FontWeight.w600,
            fontSize: 13.5,
          ),
        ),
      ),
      chipTheme: ChipThemeData(
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
        side: BorderSide(color: scheme.outlineVariant.withValues(alpha: 0.75)),
      ),
      sliderTheme: SliderThemeData(
        trackHeight: 4,
        thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 7),
        overlayShape: const RoundSliderOverlayShape(overlayRadius: 15),
        activeTrackColor: scheme.primary,
        inactiveTrackColor: scheme.surfaceContainerHighest,
        thumbColor: scheme.primary,
      ),
    );
  }
}
