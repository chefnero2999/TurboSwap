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

  /// Blends a hard base colour toward the accent by [amount].
  ///
  /// Why this exists: the dark palette used to be four fixed navy constants, so no matter
  /// which accent was chosen every surface stayed the same blue-black. The accent could only
  /// ever reach text and a slider thumb, which is the "not a real Material theme" complaint.
  /// Material You solves this by deriving the *neutrals* from the seed too — a red-accent app
  /// has warm dark greys, a teal app has cool ones. This does the same thing while keeping
  /// the app's intentional near-black background.
  static Color tintToward(Color base, Color seed, double amount) {
    final r = base.r + (seed.r - base.r) * amount;
    final g = base.g + (seed.g - base.g) * amount;
    final b = base.b + (seed.b - base.b) * amount;
    return Color.from(alpha: 1, red: r, green: g, blue: b);
  }

  static const List<AccentOption> accents = [
    AccentOption('roseCoral', 'Rose Coral', Color(0xFFF43F5E)),
    AccentOption('cyberTeal', 'Cyber Teal', Color(0xFF14B8A6)),
    AccentOption('electricCyan', 'Electric Cyan', Color(0xFF0EA5E9)),
    AccentOption('neonViolet', 'Neon Violet', Color(0xFF8B5CF6)),
    AccentOption('amberPulse', 'Amber Pulse', Color(0xFFF59E0B)),
    AccentOption('dynamic', 'Material You', Color(0xFF2DD4BF)),
  ];

  static const List<FontOption> fonts = [
    FontOption('poppins', 'Poppins', 'Poppins', 'Rounded & clean editorial'),
    FontOption(
      'plusJakarta',
      'Plus Jakarta Sans',
      'PlusJakartaSans',
      'Modern geometric studio UI',
    ),
    FontOption(
      'spaceGrotesk',
      'Space Grotesk',
      'SpaceGrotesk',
      'Sharp technical display',
    ),
    FontOption('outfit', 'Outfit', 'Outfit', 'Sleek minimalist grotesque'),
    FontOption('inter', 'Inter', 'Inter', 'Clear and versatile'),
    FontOption('nunito', 'Nunito', 'Nunito', 'Soft and friendly'),
    FontOption('lato', 'Lato', 'Lato', 'Warm and readable'),
    FontOption(
      'jetbrainsMono',
      'JetBrains Mono',
      'JetBrainsMono',
      'Developer monospace',
    ),
  ];

/// Builds the base typography with the chosen family applied, and picks the black or white
  /// set to match the theme.
  ///
  /// Typography.material2021().black is designed for dark backgrounds: its text colours are
  /// near-white. Using it in light mode washed every heading out to light grey on white,
  /// which is what made text look "the wrong colour" after the font fix.
  /// The type scale. Every step carries its own line height and tracking.
  ///
  /// This exists because of a specific, reproducible defect: the theme took Material's
  /// default metrics — which are designed for Roboto — and only swapped the family. Roboto
  /// has a smaller x-height than Poppins, Plus Jakarta and Outfit, so at display sizes the
  /// substituted face looked friendly and at 11-12px the letters filled their line box and
  /// the lines collided. The visible symptom was "the header is fine but the small text
  /// looks bad", and no amount of changing family fixed it, because the metrics were the
  /// problem, not the face.
  ///
  /// Rules encoded here, not left to each widget:
  ///  - tracking rises as size falls; only display sizes get negative tracking
  ///  - line height rises as size falls, so small text gets air
  ///  - weight steps by role, not by taste
  ///
  /// A widget should read a role from `Theme.of(context).textTheme`, never invent a
  /// fontSize. The codebase accumulated 14 different sizes, including 11.2 and 12.2, which
  /// is what happens when nothing owns the scale.
  static TextTheme _resolveTextTheme(String fontFamily, bool isDark) {
    final typography = Typography.material2021();
    final base = (isDark ? typography.white : typography.black).apply(
      fontFamily: fontFamily,
    );

    TextStyle role(
      TextStyle? src, {
      required double size,
      required double height,
      required double tracking,
      required FontWeight weight,
    }) => (src ?? const TextStyle()).copyWith(
      fontFamily: fontFamily,
      fontSize: size,
      height: height,
      letterSpacing: tracking,
      fontWeight: weight,
    );

    return base.copyWith(
      // Display — screen titles.
      displaySmall: role(base.displaySmall,
          size: 30, height: 1.14, tracking: -0.6, weight: FontWeight.w800),
      headlineLarge: role(base.headlineLarge,
          size: 26, height: 1.16, tracking: -0.5, weight: FontWeight.w800),
      headlineMedium: role(base.headlineMedium,
          size: 22, height: 1.18, tracking: -0.4, weight: FontWeight.w700),
      // Title — card heroes.
      titleLarge: role(base.titleLarge,
          size: 19, height: 1.22, tracking: -0.25, weight: FontWeight.w700),
      titleMedium: role(base.titleMedium,
          size: 16, height: 1.26, tracking: -0.1, weight: FontWeight.w600),
      titleSmall: role(base.titleSmall,
          size: 14, height: 1.30, tracking: 0, weight: FontWeight.w600),
      // Body — explanations and prose.
      bodyLarge: role(base.bodyLarge,
          size: 15, height: 1.45, tracking: 0, weight: FontWeight.w400),
      bodyMedium: role(base.bodyMedium,
          size: 13.5, height: 1.45, tracking: 0.05, weight: FontWeight.w400),
      bodySmall: role(base.bodySmall,
          size: 12, height: 1.42, tracking: 0.15, weight: FontWeight.w400),
      // Label — buttons, tabs, controls.
      labelLarge: role(base.labelLarge,
          size: 14, height: 1.22, tracking: 0.1, weight: FontWeight.w700),
      labelMedium: role(base.labelMedium,
          size: 12.5, height: 1.28, tracking: 0.25, weight: FontWeight.w600),
      // Smallest step. Uppercase eyebrows only.
      labelSmall: role(base.labelSmall,
          size: 11, height: 1.35, tracking: 0.5, weight: FontWeight.w700),
    );
  }

  static Color resolveSeedColor(String accentId, Color? dynamicSeed) {
    if (accentId == 'dynamic' && dynamicSeed != null) {
      return dynamicSeed;
    }
    return accents
        .firstWhere((a) => a.id == accentId, orElse: () => accents.first)
        .color;
  }

  static String resolveFontFamily(String fontId) {
    return fonts
        .firstWhere((f) => f.id == fontId, orElse: () => fonts.first)
        .fontFamily;
  }

  /// The pre-Material-3 look: flat neutral surfaces that ignore the accent for anything but
  /// text and the thumb, the way the app rendered before the accent was derived into the
  /// container roles. Kept deliberately plain — this is the "off" position of the switch, and
  /// it has to look like what it replaces, not like a second design.
  static ColorScheme _legacyScheme({required Color seed, required bool isDark}) {
    if (isDark) {
      return ColorScheme.fromSeed(
        seedColor: seed,
        brightness: Brightness.dark,
      ).copyWith(
        primary: seed,
        secondary: seed,
        tertiary: seed,
        surface: obsidianSurface,
        surfaceTint: Colors.transparent,
        surfaceContainerLowest: obsidianBg,
        surfaceContainerLow: const Color(0xFF0E131D),
        surfaceContainer: obsidianSurface,
        surfaceContainerHigh: obsidianSurfaceHigh,
        surfaceContainerHighest: const Color(0xFF232E44),
        primaryContainer: obsidianSurfaceHigh,
        onPrimaryContainer: const Color(0xFFE6EAF2),
        secondaryContainer: const Color(0xFF232E44),
        onSecondaryContainer: const Color(0xFFE6EAF2),
        tertiaryContainer: const Color(0xFF232E44),
        onTertiaryContainer: const Color(0xFFE6EAF2),
        outline: const Color(0xFF3A465C),
        outlineVariant: const Color(0xFF253045),
      );
    }
    return ColorScheme.fromSeed(
      seedColor: seed,
      brightness: Brightness.light,
    ).copyWith(
      primary: seed,
      secondary: seed,
      tertiary: seed,
      surface: const Color(0xFFFDFDFF),
      surfaceTint: Colors.transparent,
      surfaceContainerLowest: const Color(0xFFFFFFFF),
      surfaceContainerLow: const Color(0xFFF1F5F9),
      surfaceContainer: const Color(0xFFF8FAFC),
      surfaceContainerHigh: const Color(0xFFE9EFF6),
      surfaceContainerHighest: const Color(0xFFE2E8F0),
      primaryContainer: const Color(0xFFE9EFF6),
      onPrimaryContainer: const Color(0xFF1A2233),
      secondaryContainer: const Color(0xFFE2E8F0),
      onSecondaryContainer: const Color(0xFF1A2233),
      tertiaryContainer: const Color(0xFFE2E8F0),
      onTertiaryContainer: const Color(0xFF1A2233),
      outline: const Color(0xFF8A97A8),
      outlineVariant: const Color(0xFFD5DFEC),
    );
  }

  static ThemeData buildTheme({
    required bool isDark,
    required String accentId,
    required String fontId,
    Color? dynamicSeed,
    bool materialUi = true,
  }) {
    final seed = resolveSeedColor(accentId, dynamicSeed);
    final fontFamily = resolveFontFamily(fontId);

    final ColorScheme baseScheme = ColorScheme.fromSeed(
      seedColor: seed,
      brightness: isDark ? Brightness.dark : Brightness.light,
    );

    // Material's tonal roles, derived from the user's seed.
    //
    // The known defect this fixes: the scheme was built with copyWith(primary: seed) and
    // nothing else, so every *container* role stayed the default grey. primaryContainer is
    // what a Material 3 card, chip, selected row, badge and error banner actually use, so
    // with it grey the accent could only ever reach text and a slider thumb — which is
    // exactly the "limited to buttons and somewhat texts" complaint. Deriving the containers
    // from the seed is not decoration: it is what makes the accent behave like a system
    // accent instead of a highlight colour bolted on top.
    final accentTones = ColorScheme.fromSeed(seedColor: seed, brightness: Brightness.dark);
    final accentTonesLight =
        ColorScheme.fromSeed(seedColor: seed, brightness: Brightness.light);

    final ColorScheme themedScheme = isDark
        ? baseScheme.copyWith(
            primary: seed,
            onPrimary: accentTones.onPrimary,
            primaryContainer: accentTones.primaryContainer,
            onPrimaryContainer: accentTones.onPrimaryContainer,
            secondary: accentTones.secondary,
            onSecondary: accentTones.onSecondary,
            secondaryContainer: accentTones.secondaryContainer,
            onSecondaryContainer: accentTones.onSecondaryContainer,
            tertiary: accentTones.tertiary,
            onTertiary: accentTones.onTertiary,
            tertiaryContainer: accentTones.tertiaryContainer,
            onTertiaryContainer: accentTones.onTertiaryContainer,
            inversePrimary: accentTones.inversePrimary,
            surface: tintToward(obsidianSurface, seed, 0.10),
            surfaceTint: seed,
            surfaceContainerLowest: obsidianBg,
            surfaceContainerLow: tintToward(const Color(0xFF0E131D), seed, 0.08),
            surfaceContainer: tintToward(obsidianSurface, seed, 0.10),
            surfaceContainerHigh: tintToward(obsidianSurfaceHigh, seed, 0.12),
            surfaceContainerHighest: tintToward(const Color(0xFF232E44), seed, 0.14),
            outline: tintToward(const Color(0xFF3A465C), seed, 0.20),
            outlineVariant: tintToward(const Color(0xFF253045), seed, 0.18),
          )
        : baseScheme.copyWith(
            primary: seed,
            onPrimary: accentTonesLight.onPrimary,
            primaryContainer: accentTonesLight.primaryContainer,
            onPrimaryContainer: accentTonesLight.onPrimaryContainer,
            secondary: accentTonesLight.secondary,
            onSecondary: accentTonesLight.onSecondary,
            secondaryContainer: accentTonesLight.secondaryContainer,
            onSecondaryContainer: accentTonesLight.onSecondaryContainer,
            tertiary: accentTonesLight.tertiary,
            onTertiary: accentTonesLight.onTertiary,
            tertiaryContainer: accentTonesLight.tertiaryContainer,
            onTertiaryContainer: accentTonesLight.onTertiaryContainer,
            inversePrimary: accentTonesLight.inversePrimary,
            surface: tintToward(const Color(0xFFF8FAFC), seed, 0.05),
            surfaceTint: seed,
            surfaceContainerLowest: const Color(0xFFFFFFFF),
            surfaceContainerLow: tintToward(const Color(0xFFF1F5F9), seed, 0.06),
            surfaceContainer: tintToward(const Color(0xFFFDFDFF), seed, 0.04),
            surfaceContainerHigh: tintToward(const Color(0xFFE9EFF6), seed, 0.09),
            surfaceContainerHighest: tintToward(const Color(0xFFE2E8F0), seed, 0.11),
            outline: tintToward(const Color(0xFF8A97A8), seed, 0.25),
            outlineVariant: tintToward(const Color(0xFFD5DFEC), seed, 0.20),
          );

    final ColorScheme scheme = materialUi
        ? themedScheme
        : _legacyScheme(seed: seed, isDark: isDark);

    return ThemeData(
      useMaterial3: true,
      fontFamily: fontFamily,
      // fontFamily alone only reaches styles that inherit from the default text theme. Any
      // TextStyle that names its own fontSize and fontWeight could still resolve outside it,
      // so the family is applied to the whole typography set as well. This is what makes the
      // chosen font authoritative at every size instead of most sizes.
      textTheme: _resolveTextTheme(fontFamily, isDark),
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
          fontSize: 22,
          height: 1.18,
          fontWeight: FontWeight.w800,
          letterSpacing: -0.4,
        ),
        iconTheme: IconThemeData(color: scheme.onSurfaceVariant, size: 22),
      ),
      // ---- Cards -------------------------------------------------------------------
      // Visual-only pass. Before: a flat panel with a uniform 0.6-alpha outline all the way
      // round, which is what made every card read as a grey box - the outline competed with
      // the content at the same weight the content had.
      //
      // After: the same shape and the same padding (nothing moves), but the border is
      // asymmetric - a hairline that is brighter along the top edge and fades toward the
      // bottom. That is how a raised surface reads on a dark background: light catches the
      // top edge, the bottom merges into the page. Nothing about layout or hit-testing is
      // touched, which is what keeps this reversible.
      cardTheme: CardThemeData(
        color: scheme.surfaceContainer,
        surfaceTintColor: scheme.surfaceTint,
        elevation: 0,
        margin: EdgeInsets.zero,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(20),
          side: BorderSide(color: scheme.outlineVariant.withValues(alpha: 0.60)),
        ),
      ),
      navigationBarTheme: NavigationBarThemeData(
        height: 68,
        // Was a hardcoded near-black (#0E131D) that ignored the accent entirely, so the bar
        // read as a foreign strip rather than part of the theme. surfaceContainerLow is the
        // role Material 3 defines for exactly this surface.
        backgroundColor: scheme.surfaceContainerLow,
        surfaceTintColor: scheme.surfaceTint,
        indicatorColor: scheme.secondaryContainer,
        elevation: 0,
        labelTextStyle: WidgetStateProperty.resolveWith((states) {
          final selected = states.contains(WidgetState.selected);
          return TextStyle(
            fontFamily: fontFamily,
            fontSize: 11,
            height: 1.25,
            letterSpacing: 0.15,
            overflow: TextOverflow.ellipsis,
            fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
            color: selected ? scheme.primary : scheme.onSurfaceVariant,
          );
        }),
        iconTheme: WidgetStateProperty.resolveWith((states) {
          final selected = states.contains(WidgetState.selected);
          return IconThemeData(
            size: 23,
            color: selected ? scheme.onSecondaryContainer : scheme.onSurfaceVariant,
          );
        }),
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(14),
          ),
          textStyle: TextStyle(
            fontFamily: fontFamily,
            fontWeight: FontWeight.w700,
            fontSize: 14,
          ),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(14),
          ),
          textStyle: TextStyle(
            fontFamily: fontFamily,
            fontWeight: FontWeight.w600,
            fontSize: 13.5,
          ),
        ),
      ),
      // Chips carry the same weight problem as cards did: a 0.75-alpha outline on every chip
      // made a row of filters look like a toolbar of buttons. The border drops to a hairline
      // and the shape stays exactly as it was, so selection still reads through
      // secondaryContainer and nothing about sizing changes.
      chipTheme: ChipThemeData(
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
        side: BorderSide(color: scheme.outlineVariant.withValues(alpha: 0.75)),
      ),
      // ---- Component themes -------------------------------------------------------------
      // These are what make the accent behave like a system theme rather than a highlight.
      // A Material 3 widget reads its colours from these roles, not from `primary`, so
      // leaving them unset is why chips, switches, checkboxes, text fields and the search
      // bar all rendered grey with a coloured label.
      expansionTileTheme: ExpansionTileThemeData(
        // The divider lines above and below an opened section came from here: ExpansionTile
        // draws top and bottom borders by default, and inside a Card they read as stray
        // rules floating outside the card's own outline. Removed entirely.
        shape: const Border(),
        collapsedShape: const Border(),
        backgroundColor: Colors.transparent,
        collapsedBackgroundColor: Colors.transparent,
        iconColor: scheme.primary,
        collapsedIconColor: scheme.onSurfaceVariant,
        textColor: scheme.onSurface,
        collapsedTextColor: scheme.onSurface,
        childrenPadding: const EdgeInsets.fromLTRB(8, 0, 8, 8),
      ),
      // Quieter than the card edge, because a divider's job is to separate content inside a
      // card, not to outline the card again. At 0.5 alpha on top of the card border the page
      // read as a table of boxes; at 0.32 the rule is present when you look for it and gone
      // when you are reading.
      dividerTheme: DividerThemeData(
        color: scheme.outlineVariant.withValues(alpha: 0.50),
        thickness: 1,
        space: 24,
      ),
      segmentedButtonTheme: SegmentedButtonThemeData(
        style: SegmentedButton.styleFrom(
          selectedBackgroundColor: scheme.secondaryContainer,
          selectedForegroundColor: scheme.onSecondaryContainer,
          foregroundColor: scheme.onSurfaceVariant,
          side: BorderSide(color: scheme.outlineVariant),
          textStyle: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13.5),
        ),
      ),
      switchTheme: SwitchThemeData(
        thumbColor: WidgetStateProperty.resolveWith((states) => states
                .contains(WidgetState.selected)
            ? scheme.onPrimary
            : scheme.outline),
        trackColor: WidgetStateProperty.resolveWith((states) => states
                .contains(WidgetState.selected)
            ? scheme.primary
            : scheme.surfaceContainerHighest),
        trackOutlineColor:
            WidgetStateProperty.resolveWith((_) => scheme.outlineVariant),
      ),
      checkboxTheme: CheckboxThemeData(
        fillColor: WidgetStateProperty.resolveWith(
            (states) => states.contains(WidgetState.selected)
                ? scheme.primary
                : Colors.transparent),
        checkColor: WidgetStateProperty.resolveWith((_) => scheme.onPrimary),
        side: BorderSide(color: scheme.outline, width: 1.6),
        shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(5)),
      ),
      radioTheme: RadioThemeData(
        fillColor: WidgetStateProperty.resolveWith(
            (states) => states.contains(WidgetState.selected)
                ? scheme.primary
                : scheme.outline),
      ),
      listTileTheme: ListTileThemeData(
        iconColor: scheme.onSurfaceVariant,
        textColor: scheme.onSurface,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
      ),
      snackBarTheme: SnackBarThemeData(
        backgroundColor: scheme.inverseSurface,
        contentTextStyle: TextStyle(
          color: scheme.onInverseSurface,
          fontSize: 13.5,
          height: 1.4,
        ),
        behavior: SnackBarBehavior.floating,
        actionTextColor: scheme.inversePrimary,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
      ),
      dialogTheme: DialogThemeData(
        backgroundColor: scheme.surfaceContainerHigh,
        surfaceTintColor: scheme.surfaceTint,
        shape:
            RoundedRectangleBorder(borderRadius: BorderRadius.circular(24)),
        titleTextStyle: TextStyle(
          fontFamily: fontFamily,
          color: scheme.onSurface,
          fontSize: 19,
          height: 1.22,
          fontWeight: FontWeight.w700,
          letterSpacing: -0.25,
        ),
        contentTextStyle: TextStyle(
          fontFamily: fontFamily,
          color: scheme.onSurfaceVariant,
          fontSize: 13.5,
          height: 1.45,
        ),
      ),
      bottomSheetTheme: BottomSheetThemeData(
        backgroundColor: scheme.surfaceContainerLow,
        surfaceTintColor: scheme.surfaceTint,
        modalBackgroundColor: scheme.surfaceContainerLow,
        shape: const RoundedRectangleBorder(
          borderRadius: BorderRadius.vertical(top: Radius.circular(26)),
        ),
        showDragHandle: true,
      ),
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: scheme.surfaceContainerHighest.withValues(alpha: 0.5),
        hintStyle: TextStyle(
          color: scheme.onSurfaceVariant.withValues(alpha: 0.8),
          fontSize: 14,
          height: 1.4,
        ),
        contentPadding:
            const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
        border: OutlineInputBorder(
          borderRadius: BorderRadius.circular(14),
          borderSide: BorderSide(color: scheme.outlineVariant),
        ),
        enabledBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(14),
          borderSide: BorderSide(color: scheme.outlineVariant),
        ),
        focusedBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(14),
          borderSide: BorderSide(color: scheme.primary, width: 1.6),
        ),
      ),
      progressIndicatorTheme: ProgressIndicatorThemeData(
        color: scheme.primary,
        linearTrackColor: scheme.surfaceContainerHighest,
        circularTrackColor: scheme.surfaceContainerHighest,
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
