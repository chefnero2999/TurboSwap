import 'package:material_ui/material_ui.dart';

import '../services/engine_bridge.dart';
import '../widgets/storage_report_card.dart';
import '../widgets/setup_storage_card.dart';
import '../theme/app_theme.dart';

class SettingsScreen extends StatefulWidget {
  final AppSettingsModel settings;
  final ModelsSnapshot models;
  final Color? dynamicSeed;
  final Future<void> Function(Map<String, dynamic> patch) onUpdateSettings;
  final VoidCallback onOpenOnboarding;
  final VoidCallback onRefreshModels;

  const SettingsScreen({
    super.key,
    required this.settings,
    required this.models,
    required this.dynamicSeed,
    required this.onUpdateSettings,
    required this.onOpenOnboarding,
    required this.onRefreshModels,
  });

  @override
  State<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends State<SettingsScreen> {
  final TextEditingController _searchCtrl = TextEditingController();
  final ScrollController _listCtrl = ScrollController();
  String _query = '';

  @override
  void dispose() {
    _searchCtrl.dispose();
    _listCtrl.dispose();
    super.dispose();
  }

  void _setQuery(String value) {
    setState(() => _query = value);
    if (_listCtrl.hasClients) _listCtrl.jumpTo(0);
  }

  /// Search across a setting's keyword blob.
  ///
  /// The old version was `RegExp('(?:^|\\s)' + query)` — which demands the whole query match
  /// contiguously from the start of a word. So "codec" worked, "odec" did not, and a two-word
  /// query like "pin lock" could never match anything unless that exact phrase happened to be
  /// in the blob. That is why search felt useless.
  ///
  /// Now: split on whitespace, and require every token to start a word in the blob, in any
  /// order. Typing "lock pin" finds the same settings as "pin lock".
  ///
  /// Token length matters. A prefix match on a one- or two-letter token is nearly always a
  /// false positive, and substring matching is worse: the query "PIN" matched "Po**pin**s",
  /// so searching for the Vault PIN showed the font list and hid the Vault. Tokens shorter
  /// than three characters must match a whole word instead of a prefix.
  bool _matches(String keywords) {
    final q = _query.trim().toLowerCase();
    if (q.isEmpty) return true;
    final haystack = keywords.toLowerCase();
    final words = haystack
        .split(RegExp(r'[^a-z0-9]+'))
        .where((w) => w.isNotEmpty)
        .toList();
    for (final token in q.split(RegExp(r'\s+')).where((t) => t.isNotEmpty)) {
      final hit = token.length < 3
          ? words.any((w) => w == token)
          : words.any((w) => w.startsWith(token));
      if (!hit) return false;
    }
    return true;
  }

  String _fmtBytes(int bytes) {
    if (bytes <= 0) return '0 MB';
    return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
  }

  Future<void> _configurePin(BuildContext context) async {
    final ctrl = TextEditingController();
    final res = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(
          widget.settings.vaultPinSet
              ? 'Update or Remove Vault PIN'
              : 'Set Vault PIN',
        ),
        content: TextField(
          controller: ctrl,
          keyboardType: TextInputType.number,
          obscureText: true,
          maxLength: 8,
          decoration: const InputDecoration(
            labelText: '4–8 digit PIN (leave empty to remove)',
            border: OutlineInputBorder(),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: const Text('Cancel'),
          ),
          if (widget.settings.vaultPinSet)
            TextButton(
              onPressed: () => Navigator.pop(ctx, ''),
              child: const Text('Disable PIN'),
            ),
          FilledButton(
            onPressed: () => Navigator.pop(ctx, ctrl.text.trim()),
            child: const Text('Save'),
          ),
        ],
      ),
    );
    if (res == null) return;
    if (res.isNotEmpty && res.length < 4) {
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('PIN must be at least 4 digits')),
        );
      }
      return;
    }
    await EngineBridge.setVaultPin(res);
    await widget.onUpdateSettings({});
    if (context.mounted) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            res.isEmpty ? 'Vault PIN removed' : 'Vault PIN updated',
          ),
        ),
      );
    }
  }

  /// One GlobalKey per group, used only to scroll the first section of that group into view.
  final Map<SettingsGroup, GlobalKey> _groupKeys = {
    for (final g in SettingsGroup.values) g: GlobalKey(),
  };

  /// Scrolls to the first section of a group. Search is cleared first, because a group the
  /// query excludes has no visible section to jump to, and jumping to nothing looks broken.
  void _jumpToGroup(SettingsGroup group) {
    if (_query.isNotEmpty) {
      _searchCtrl.clear();
      _setQuery('');
    }
    WidgetsBinding.instance.addPostFrameCallback((_) {
      final ctx = _groupKeys[group]?.currentContext;
      if (ctx == null) return;
      Scrollable.ensureVisible(
        ctx,
        alignment: 0.0,
        duration: const Duration(milliseconds: 220),
        curve: Curves.easeOut,
      );
    });
  }

  @override
  Widget build(BuildContext context) {
    final settings = widget.settings;
    final models = widget.models;
    final dynamicSeed = widget.dynamicSeed;
    final onUpdateSettings = widget.onUpdateSettings;
    final onOpenOnboarding = widget.onOpenOnboarding;
    final onRefreshModels = widget.onRefreshModels;
    final cs = Theme.of(context).colorScheme;
    final isDark = settings.themeMode != 'light';
    final showAppearance = _matches(
      'appearance theme mode dark light obsidian accent color material you palette',
    );
    final showFonts = _matches(
      'fonts typography font family plus jakarta poppins space grotesk outfit inter nunito lato jetbrains mono',
    );
    final showPipeline = _matches(
      'neural pipeline performance swapper masker restorer hififace hyperswap simswap xseg bisenet gfpgan gpen threads preview resolution',
    );
    final showCodecs = _matches(
      'photo video export codec png jpeg quality h264 hevc h265 bitrate mbps',
    );
    final showStudioDefaults = _matches(
      'default studio parameters anti mosaic identity blend skin color match 3d relight feather hd restore mask expand gaze eye preserve occlusion',
    );
    final showVideoDefaults = _matches(
      'video engine defaults adaptive neural keyframe interval resolution fps cap live preview metrics face recognition partial auto ducking bgm',
    );
    final showDiagnostics = _matches(
      'diagnostics debug logs bug report offline zero network wifi privacy',
    );
    final showVaultSecurity = _matches(
      'vault privacy security pin passcode device lock',
    );
    final showStorage = _matches(
      'storage setup preview cache clear app gallery purge onboarding walkthrough',
    );
    final anyMatch =
        showAppearance ||
        showFonts ||
        showPipeline ||
        showCodecs ||
        showStudioDefaults ||
        showVideoDefaults ||
        showDiagnostics ||
        showVaultSecurity ||
        showStorage;

    return Scaffold(
      appBar: AppBar(title: const Text('Settings')),
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 4, 16, 12),
            child: TextField(
              controller: _searchCtrl,
              onChanged: _setQuery,
              decoration: InputDecoration(
                hintText: 'Search settings',
                prefixIcon: const Icon(Icons.search_rounded, size: 20),
                suffixIcon: _query.isNotEmpty
                    ? IconButton(
                        icon: const Icon(Icons.close_rounded, size: 18),
                        onPressed: () {
                          _searchCtrl.clear();
                          _setQuery('');
                        },
                      )
                    : null,
                isDense: true,
                contentPadding: const EdgeInsets.symmetric(vertical: 10),
                border: OutlineInputBorder(
                  borderRadius: BorderRadius.circular(14),
                ),
              ),
            ),
          ),
          // ---- Group index ------------------------------------------------------------------
          // Fifteen collapsible cards in one scroll is a wall even when every card is fine.
          // This strip names the five groups, shows how many sections each holds, and jumps to
          // the first one. It is deliberately NOT a TabBar: tabs would hide sections behind a
          // page change, and the rule from the owner's own reports is that two things you are
          // comparing are never hidden from each other. Jumping keeps all nine in one list.
          _SettingsGroupIndex(
            query: _query,
            onJump: _jumpToGroup,
          ),
          Expanded(
            child: ListView(
              controller: _listCtrl,
              // 28 was not enough: the last card's collapsed header sat partly behind the
              // navigation bar, so "Diagnostics & Bug Reporting" looked cut in half. The
              // extra space is real scrollable room, not a margin.
              padding: const EdgeInsets.fromLTRB(16, 0, 16, 96),
              children: [
                if (!anyMatch)
                  Padding(
                    padding: const EdgeInsets.symmetric(vertical: 40),
                    child: Center(
                      child: Text(
                        'No settings match "$_query"',
                        style: TextStyle(
                          color: cs.onSurfaceVariant,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                  ),

                // 1. Appearance: Theme & Accents
                if (showAppearance) ...[
                  _SettingsSection(
                    key: _groupKeys[SettingsGroup.lookAndFeel],
                    title: 'Appearance & Theme',
                    subtitle: 'Themes and accent colors',
                    icon: Icons.palette_rounded,
                    group: SettingsGroup.lookAndFeel,
                    searching: _query.trim().isNotEmpty,
                    query: _query,
                    child: Card(
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Row(
                              children: [
                                const Expanded(
                                  child: Column(
                                    crossAxisAlignment:
                                        CrossAxisAlignment.start,
                                    children: [
                                      Text(
                                        'Theme Mode',
                                        style: TextStyle(
                                          fontWeight: FontWeight.w700,
                                          fontSize: 14.5,
                                        ),
                                      ),
                                      SizedBox(height: 2),
                                      Text(
                                        'Choose Dark Obsidian or Crisp Light surface',
                                        style: TextStyle(fontSize: 12),
                                      ),
                                    ],
                                  ),
                                ),
                                SegmentedButton<String>(
                                  segments: const [
                                    ButtonSegment(
                                      value: 'dark',
                                      icon: Icon(
                                        Icons.dark_mode_rounded,
                                        size: 17,
                                      ),
                                      label: Text('Dark'),
                                    ),
                                    ButtonSegment(
                                      value: 'light',
                                      icon: Icon(
                                        Icons.light_mode_rounded,
                                        size: 17,
                                      ),
                                      label: Text('Light'),
                                    ),
                                  ],
                                  selected: {isDark ? 'dark' : 'light'},
                                  onSelectionChanged: (s) =>
                                      onUpdateSettings({'themeMode': s.first}),
                                ),
                              ],
                            ),
                            const SizedBox(height: 6),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              secondary: Icon(Icons.auto_awesome_rounded, color: cs.primary),
                              title: const Text(
                                'Material system theme',
                                style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14),
                              ),
                              subtitle: const Text(
                                'On: your accent tints cards, chips and controls. Off: the '
                                'older flat look.',
                                style: TextStyle(fontSize: 11.5),
                              ),
                              value: settings.materialThemeUi,
                              onChanged: (v) =>
                                  onUpdateSettings({'materialThemeUi': v}),
                            ),
                            const SizedBox(height: 10),
                            const Text(
                              'App-Wide Accent Color',
                              style: TextStyle(
                                fontWeight: FontWeight.w700,
                                fontSize: 13.5,
                              ),
                            ),
                            const SizedBox(height: 10),
                            Wrap(
                              spacing: 10,
                              runSpacing: 10,
                              children: AppTheme.accents.map((acc) {
                                final color =
                                    (acc.id == 'dynamic' && dynamicSeed != null)
                                    ? dynamicSeed
                                    : acc.color;
                                final selected = settings.accentId == acc.id;
                                return GestureDetector(
                                  onTap: () =>
                                      onUpdateSettings({'accentId': acc.id}),
                                  child: Container(
                                    padding: const EdgeInsets.symmetric(
                                      horizontal: 11,
                                      vertical: 7,
                                    ),
                                    decoration: BoxDecoration(
                                      borderRadius: BorderRadius.circular(12),
                                      color: selected
                                          ? color.withValues(alpha: 0.18)
                                          : cs.surfaceContainerHigh,
                                      border: Border.all(
                                        color: selected
                                            ? color
                                            : cs.outlineVariant.withValues(
                                                alpha: 0.6,
                                              ),
                                        width: selected ? 1.6 : 1,
                                      ),
                                    ),
                                    child: Row(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        Container(
                                          width: 14,
                                          height: 14,
                                          decoration: BoxDecoration(
                                            color: color,
                                            shape: BoxShape.circle,
                                          ),
                                          child: selected
                                              ? Icon(
                                                  Icons.check_rounded,
                                                  size: 10,
                                                  // Was a fixed white tick, which vanished on
                                                  // Amber Pulse. Choose against the swatch's
                                                  // own brightness instead.
                                                  color: color.computeLuminance() > 0.6
                                                      ? Colors.black87
                                                      : Colors.white,
                                                )
                                              : null,
                                        ),
                                        const SizedBox(width: 7),
                                        Text(
                                          acc.label,
                                          style: TextStyle(
                                            fontSize: 12.2,
                                            fontWeight: selected
                                                ? FontWeight.w700
                                                : FontWeight.w500,
                                          ),
                                        ),
                                      ],
                                    ),
                                  ),
                                );
                              }).toList(),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
                ],

                // 3. App-Wide Typography
                if (showFonts) ...[
                  _SettingsSection(
                    title: 'Fonts',
                    subtitle:
                        '${AppTheme.fonts.where((f) => f.id == settings.fontId).firstOrNull?.label ?? "Poppins"} · offline fonts',
                    icon: Icons.font_download_rounded,
                    group: SettingsGroup.lookAndFeel,
                    searching: _query.trim().isNotEmpty,
                    query: _query,
                    child: Card(
                      child: Column(
                        children: AppTheme.fonts.map((f) {
                          final selected = settings.fontId == f.id;
                          return ListTile(
                            onTap: () => onUpdateSettings({'fontId': f.id}),
                            leading: Icon(
                              selected
                                  ? Icons.radio_button_checked_rounded
                                  : Icons.radio_button_off_rounded,
                              color: selected
                                  ? cs.primary
                                  : cs.onSurfaceVariant,
                            ),
                            title: Text(
                              f.label,
                              style: TextStyle(
                                fontFamily: f.fontFamily,
                                fontWeight: FontWeight.w700,
                                fontSize: 14.5,
                              ),
                            ),
                            subtitle: Text(
                              f.tagline,
                              style: TextStyle(
                                fontFamily: f.fontFamily,
                                fontSize: 12,
                              ),
                            ),
                          );
                        }).toList(),
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
                ],

                // 4. Neural Pipeline & Performance
                if (showPipeline) ...[
                  _SettingsSection(
                    key: _groupKeys[SettingsGroup.engine],
                    title: 'Neural Pipeline & Performance',
                    subtitle: 'Models, CPU threads and preview',
                    icon: Icons.tune_rounded,
                    group: SettingsGroup.engine,
                    searching: _query.trim().isNotEmpty,
                    query: _query,
                    child: Card(
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            _ModelPickerRow(
                              label: 'Active Face Swapper',
                              value: settings.activeSwapper,
                              options: const [
                                ('auto', 'Auto (Best Installed)'),
                                ('hififace', 'HiFiFace-256 (Fast)'),
                                ('hyperswap_1a', 'HyperSwap 1A (FP16)'),
                                ('simswap_256', 'SimSwap 256'),
                              ],
                              onChanged: (v) =>
                                  onUpdateSettings({'activeSwapper': v}),
                            ),
                            const SizedBox(height: 12),
                            _ModelPickerRow(
                              label: 'Occlusion Masker',
                              value: settings.activeMasker,
                              options: const [
                                ('auto', 'Auto (XSeg / BiSeNet)'),
                                ('xseg_1', 'XSeg-1 (256px Fast)'),
                                ('bisenet_r34', 'BiSeNet ResNet34 HQ'),
                                ('bisenet', 'BiSeNet ResNet18'),
                              ],
                              onChanged: (v) =>
                                  onUpdateSettings({'activeMasker': v}),
                            ),
                            const SizedBox(height: 12),
                            _ModelPickerRow(
                              label: 'Face Restorer',
                              value: settings.activeRestorer,
                              options: const [
                                ('auto', 'Auto (GFPGAN / GPEN)'),
                                ('gfpgan_14', 'GFPGAN v1.4 (512px)'),
                                ('gpen_512', 'GPEN-BFR-512 Ultra'),
                                ('gpen', 'GPEN-BFR-256 Fast'),
                              ],
                              onChanged: (v) =>
                                  onUpdateSettings({'activeRestorer': v}),
                            ),
                            const Divider(height: 24),
                            const Text(
                              'Execution Provider',
                              style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5),
                            ),
                            const SizedBox(height: 6),
                            const Text(
                              'Video tab engine only. V2 has its own runtime and is never affected by this setting.',
                              style: TextStyle(fontSize: 11.5),
                            ),
                            const SizedBox(height: 8),
                            SegmentedButton<String>(
                              segments: const [
                                ButtonSegment(value: 'neon', label: Text('CPU Only')),
                                ButtonSegment(value: 'xnnpack', label: Text('XNNPACK')),
                                ButtonSegment(value: 'nnapi', label: Text('NNAPI')),
                              ],
                              selected: {
                                settings.acceleratorMode == 'neon'
                                    ? 'neon'
                                    : settings.acceleratorMode == 'nnapi'
                                        ? 'nnapi'
                                        : 'xnnpack',
                              },
                              onSelectionChanged: (sel) =>
                                  onUpdateSettings({'acceleratorMode': sel.first}),
                            ),
                            const SizedBox(height: 6),
                            Text(
                              switch (settings.acceleratorMode) {
                                'neon' =>
                                  'CPU Only: no accelerator at all. Slowest, and the safest.',
                                'nnapi' =>
                                  'NNAPI: runs supported steps on the NPU/DSP. Falls back '
                                      'to CPU when the driver cannot run the model.',
                                _ =>
                                  'XNNPACK: faster CPU maths. The default.',
                              },
                              style: const TextStyle(fontSize: 11.5),
                            ),
                            if (settings.acceleratorMode != 'neon') ...[
                              const SizedBox(height: 12),
                              Row(
                                children: [
                                  const Expanded(
                                    child: Text(
                                      'XNNPACK Threads',
                                      style: TextStyle(
                                        fontWeight: FontWeight.w700,
                                        fontSize: 13.5,
                                      ),
                                    ),
                                  ),
                                  Text(
                                    '${settings.xnnpackThreads} threads',
                                    style: TextStyle(
                                      fontWeight: FontWeight.w700,
                                      color: cs.primary,
                                    ),
                                  ),
                                ],
                              ),
                              Slider(
                                value: settings.xnnpackThreads.toDouble().clamp(1, 8),
                                min: 1,
                                max: 8,
                                divisions: 7,
                                onChanged: (v) =>
                                    onUpdateSettings({'xnnpackThreads': v.round()}),
                              ),
                              const Text(
                                'Keep it at or below your big-core count. Higher is slower, '
                                'not faster.',
                                style: TextStyle(fontSize: 11.5),
                              ),
                            ],
                            if (settings.acceleratorMode == 'nnapi') ...[
                              SwitchListTile(
                                contentPadding: EdgeInsets.zero,
                                title: const Text('Allow FP16 on the accelerator'),
                                subtitle: const Text(
                                  'On by default. Chips run half precision best. '
                                  'Turn off only if a face shows banding.',
                                ),
                                value: settings.nnapiFp16,
                                onChanged: (v) => onUpdateSettings({'nnapiFp16': v}),
                              ),
                              SwitchListTile(
                                contentPadding: EdgeInsets.zero,
                                title: const Text('Forbid CPU fallback (strict)'),
                                subtitle: const Text(
                                  'Every step must run on the chip, or the model drops to CPU. '
                                  'For testing only.',
                                ),
                                value: settings.nnapiStrict,
                                onChanged: (v) => onUpdateSettings({'nnapiStrict': v}),
                              ),
                            ],
                            const Divider(height: 24),
                            Row(
                              children: [
                                // Named for what it actually does. The old label claimed
                                // XNNPACK was selectable here; it is not, and there is no
                                // switch for it anywhere in the app.
                                const Expanded(
                                  child: Text(
                                    'ONNX CPU Threads',
                                    style: TextStyle(
                                      fontWeight: FontWeight.w700,
                                      fontSize: 13.5,
                                    ),
                                  ),
                                ),
                                Text(
                                  '${settings.onnxThreads} threads',
                                  style: TextStyle(
                                    fontWeight: FontWeight.w700,
                                    color: cs.primary,
                                  ),
                                ),
                              ],
                            ),
                            Slider(
                              value: settings.onnxThreads.toDouble().clamp(
                                2,
                                6,
                              ),
                              min: 2,
                              max: 6,
                              divisions: 4,
                              onChanged: (v) =>
                                  onUpdateSettings({'onnxThreads': v.round()}),
                            ),
                            const Text(
                              'Applies to the face models in the Video tab. The V2 tab has its own thread setting.',
                              style: TextStyle(fontSize: 11.5),
                            ),
                            const SizedBox(height: 6),
                            const Text(
                              'Working Preview Resolution',
                              style: TextStyle(
                                fontWeight: FontWeight.w700,
                                fontSize: 13.5,
                              ),
                            ),
                            const SizedBox(height: 8),
                            SegmentedButton<int>(
                              segments: const [
                                ButtonSegment(
                                  value: 960,
                                  label: Text('960px Fast'),
                                ),
                                ButtonSegment(
                                  value: 1280,
                                  label: Text('1280px'),
                                ),
                                ButtonSegment(
                                  value: 1440,
                                  label: Text('1440px HQ'),
                                ),
                              ],
                              selected: {
                                [
                                      960,
                                      1280,
                                      1440,
                                    ].contains(settings.previewMaxSide)
                                    ? settings.previewMaxSide
                                    : 1280,
                              },
                              onSelectionChanged: (s) =>
                                  onUpdateSettings({'previewMaxSide': s.first}),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
                ],

                // 7. Video Engine Defaults
                if (showVideoDefaults) ...[
                  _SettingsSection(
                    title: 'Video Engine Defaults',
                    subtitle: 'Existing video settings',
                    icon: Icons.movie_creation_rounded,
                    group: SettingsGroup.engine,
                    searching: _query.trim().isNotEmpty,
                    query: _query,
                    child: Card(
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Row(
                              children: [
                                const Expanded(
                                  child: Text(
                                    'Default Keyframe Interval',
                                    style: TextStyle(
                                      fontWeight: FontWeight.w600,
                                    ),
                                  ),
                                ),
                                Text(
                                  settings.defaultVideoKeyframe == 1
                                      ? 'Every frame'
                                      : 'Reuse ${settings.defaultVideoKeyframe}',
                                  style: TextStyle(
                                    fontWeight: FontWeight.w700,
                                    color: cs.primary,
                                  ),
                                ),
                              ],
                            ),
                            Text(
                              'How many frames a swapped patch is reused before a full neural '
                              'pass. Real motion, scene cuts and expression changes still force '
                              'a fresh pass. 1 means swap every frame, which is the slowest '
                              'setting and rarely worth it.',
                              style: TextStyle(fontSize: 11.6, color: cs.onSurfaceVariant),
                            ),
                            Slider(
                              value: settings.defaultVideoKeyframe
                                  .toDouble()
                                  .clamp(1, 20),
                              min: 1,
                              max: 20,
                              divisions: 19,
                              onChanged: (v) => onUpdateSettings({
                                'defaultVideoKeyframe': v.round(),
                              }),
                            ),
                            if (settings.defaultVideoKeyframe > 6)
                              Padding(
                                padding: const EdgeInsets.only(bottom: 8),
                                child: Text(
                                  'Above 6 may increase face drift or mouth artifacts. Test before a full render.',
                                  style: TextStyle(
                                    fontSize: 12,
                                    color: cs.error,
                                  ),
                                ),
                              ),
                            const Divider(height: 24),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              secondary: Icon(Icons.threesixty_rounded, color: cs.primary),
                              title: const Text(
                                'Turned-angle tracking',
                                style: TextStyle(fontWeight: FontWeight.w600, fontSize: 13.8),
                              ),
                              subtitle: Text(
                                settings.profileTracking
                                    ? 'Keeps swapping when the head turns far enough that only one '
                                        'side of the face is visible, by carrying the hidden points '
                                        'from the last clear frame. It refuses rather than guessing '
                                        'when the face moves too fast.'
                                    : 'Off: a face seen from a steep side angle is left unswapped '
                                        'until it turns back.',
                                style: const TextStyle(fontSize: 11.4),
                              ),
                              value: settings.profileTracking,
                              onChanged: (v) => onUpdateSettings({'profileTracking': v}),
                            ),
                            const Divider(height: 1),
                            ListTile(
                              contentPadding: EdgeInsets.zero,
                              leading: Icon(Icons.face_retouching_natural_rounded, color: cs.primary),
                              title: const Text(
                                'Face detection strength',
                                style: TextStyle(fontWeight: FontWeight.w600, fontSize: 13.8),
                              ),
                              subtitle: Text(
                                switch (settings.faceTrackingQuality) {
                                  'accurate' => 'Accurate: finds small and tilted faces better, '
                                      'costs more per detection.',
                                  'aggressive' => 'Aggressive: smallest faces, contours, widest '
                                      'search. Slowest, and can latch onto a poster or reflection.',
                                  _ => 'Balanced: fast detector on a cropped region. The default, '
                                      'and the best speed per face found.',
                                },
                                style: const TextStyle(fontSize: 11.4),
                              ),
                              trailing: DropdownButton<String>(
                                value: settings.faceTrackingQuality,
                                underline: const SizedBox.shrink(),
                                items: const [
                                  DropdownMenuItem(value: 'balanced', child: Text('Balanced')),
                                  DropdownMenuItem(value: 'accurate', child: Text('Accurate')),
                                  DropdownMenuItem(value: 'aggressive', child: Text('Aggressive')),
                                ],
                                onChanged: (v) {
                                  if (v != null) onUpdateSettings({'faceTrackingQuality': v});
                                },
                              ),
                            ),
                            Wrap(
                              spacing: 8,
                              children: [
                                for (final r in [720, 1080, 1920])
                                  ChoiceChip(
                                    label: Text(
                                      r == 1920 ? 'Original' : '${r}p',
                                    ),
                                    selected:
                                        settings.defaultVideoResolution == r,
                                    onSelected: (_) => onUpdateSettings({
                                      'defaultVideoResolution': r,
                                    }),
                                  ),
                                for (final f in [15, 24, 0])
                                  ChoiceChip(
                                    label: Text(f == 0 ? 'Orig FPS' : '$f fps'),
                                    selected: settings.defaultVideoFpsCap == f,
                                    onSelected: (_) => onUpdateSettings({
                                      'defaultVideoFpsCap': f,
                                    }),
                                  ),
                              ],
                            ),
                            const SizedBox(height: 6),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'Live Preview While Rendering',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              value: settings.defaultVideoLivePreview,
                              onChanged: (v) => onUpdateSettings({
                                'defaultVideoLivePreview': v,
                              }),
                            ),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'Show Live Metrics & Logic',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              value: settings.defaultVideoShowMetrics,
                              onChanged: (v) => onUpdateSettings({
                                'defaultVideoShowMetrics': v,
                              }),
                            ),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'Face Recognition Metric by Default',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              value: settings.defaultVideoFaceRecMetric,
                              onChanged: (v) => onUpdateSettings({
                                'defaultVideoFaceRecMetric': v,
                              }),
                            ),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'Keep Partial Video on Cancel',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              subtitle: const Text(
                                'Finalizes half-rendered MP4 into App Gallery',
                                style: TextStyle(fontSize: 11.5),
                              ),
                              value: settings.autoSavePartialVideo,
                              onChanged: (v) =>
                                  onUpdateSettings({'autoSavePartialVideo': v}),
                            ),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'BGM Auto-Ducking by Default',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              value: settings.defaultAudioDucking,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultAudioDucking': v}),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
                ],

                // 5. Export Format & Video Codec
                if (showCodecs) ...[
                  _SettingsSection(
                    key: _groupKeys[SettingsGroup.output],
                    title: 'Photo & Video Export Codecs',
                    subtitle: 'Formats and quality',
                    icon: Icons.save_alt_rounded,
                    group: SettingsGroup.output,
                    searching: _query.trim().isNotEmpty,
                    query: _query,
                    child: Card(
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text(
                                  'Photo Export',
                                  style: TextStyle(
                                    fontWeight: FontWeight.w700,
                                    fontSize: 14,
                                  ),
                                ),
                                const SizedBox(height: 8),
                                SegmentedButton<String>(
                                  segments: const [
                                    ButtonSegment(
                                      value: 'png',
                                      label: Text('PNG Lossless'),
                                    ),
                                    ButtonSegment(
                                      value: 'jpeg',
                                      label: Text('JPEG'),
                                    ),
                                  ],
                                  selected: {settings.exportFormat},
                                  onSelectionChanged: (s) => onUpdateSettings({
                                    'exportFormat': s.first,
                                  }),
                                ),
                              ],
                            ),
                            if (settings.exportFormat == 'jpeg') ...[
                              const SizedBox(height: 12),
                              Row(
                                children: [
                                  const Expanded(
                                    child: Text(
                                      'JPEG Quality',
                                      style: TextStyle(
                                        fontWeight: FontWeight.w600,
                                      ),
                                    ),
                                  ),
                                  Text(
                                    '${settings.exportJpegQuality}%',
                                    style: TextStyle(
                                      fontWeight: FontWeight.w700,
                                      color: cs.primary,
                                    ),
                                  ),
                                ],
                              ),
                              Slider(
                                value: settings.exportJpegQuality
                                    .toDouble()
                                    .clamp(80, 100),
                                min: 80,
                                max: 100,
                                divisions: 20,
                                onChanged: (v) => onUpdateSettings({
                                  'exportJpegQuality': v.round(),
                                }),
                              ),
                            ],
                            const Divider(height: 20),
                            Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text(
                                  'Video Codec',
                                  style: TextStyle(
                                    fontWeight: FontWeight.w700,
                                    fontSize: 14,
                                  ),
                                ),
                                const SizedBox(height: 8),
                                SegmentedButton<String>(
                                  segments: const [
                                    ButtonSegment(
                                      value: 'h264',
                                      label: Text('H.264 AVC'),
                                    ),
                                    ButtonSegment(
                                      value: 'hevc',
                                      label: Text('H.265 HEVC'),
                                    ),
                                  ],
                                  selected: {settings.videoCodec},
                                  onSelectionChanged: (s) =>
                                      onUpdateSettings({'videoCodec': s.first}),
                                ),
                              ],
                            ),
                            const SizedBox(height: 12),
                            Row(
                              children: [
                                const Expanded(
                                  child: Text(
                                    'Video Target Bitrate',
                                    style: TextStyle(
                                      fontWeight: FontWeight.w600,
                                    ),
                                  ),
                                ),
                                Text(
                                  '${settings.videoBitrateMbps} Mbps',
                                  style: TextStyle(
                                    fontWeight: FontWeight.w700,
                                    color: cs.primary,
                                  ),
                                ),
                              ],
                            ),
                            Slider(
                              value: settings.videoBitrateMbps.toDouble().clamp(
                                4,
                                24,
                              ),
                              min: 4,
                              max: 24,
                              divisions: 10,
                              onChanged: (v) => onUpdateSettings({
                                'videoBitrateMbps': v.round(),
                              }),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
                ],

                // 6. Default Studio Tuning
                if (showStudioDefaults) ...[
                  _SettingsSection(
                    title: 'Default Studio Parameters',
                    subtitle: 'Photo editing defaults',
                    icon: Icons.display_settings_rounded,
                    group: SettingsGroup.output,
                    searching: _query.trim().isNotEmpty,
                    query: _query,
                    child: Card(
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Column(
                          children: [
                            _DefaultSliderRow(
                              label: 'Anti-Mosaic Smoothing',
                              value: settings.defaultAntiMosaic,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultAntiMosaic': v}),
                            ),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              secondary: Icon(Icons.compare_rounded,
                                  color: cs.primary),
                              title: const Text(
                                'Split compare after a swap',
                                style: TextStyle(
                                    fontWeight: FontWeight.w700, fontSize: 14),
                              ),
                              subtitle: const Text(
                                'On: a finished swap opens with a before/after slider. '
                                'Off: it opens as one full image. The Split button in '
                                'Studio still works either way.',
                                style: TextStyle(fontSize: 11.5),
                              ),
                              value: settings.studioSplitCompare,
                              onChanged: (v) =>
                                  onUpdateSettings({'studioSplitCompare': v}),
                            ),
                            _DefaultSliderRow(
                              label: 'Identity Blend',
                              value: settings.defaultIdentityBlend,
                              min: 0.35,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultIdentityBlend': v}),
                            ),
                            _DefaultSliderRow(
                              label: 'Skin Color Match',
                              value: settings.defaultSkinMatch,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultSkinMatch': v}),
                            ),
                            _DefaultSliderRow(
                              label: '3D Relight Match',
                              value: settings.defaultRelight,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultRelight': v}),
                            ),
                            _DefaultSliderRow(
                              label: 'Edge Feather',
                              value: settings.defaultFeather,
                              min: 0.15,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultFeather': v}),
                            ),
                            _DefaultSliderRow(
                              label: 'HD Restore Blend',
                              value: settings.defaultRestoreStrength,
                              onChanged: (v) => onUpdateSettings({
                                'defaultRestoreStrength': v,
                              }),
                            ),
                            Row(
                              children: [
                                const Expanded(
                                  child: Text(
                                    'Mask Expand / Shrink',
                                    style: TextStyle(
                                      fontSize: 13,
                                      fontWeight: FontWeight.w600,
                                    ),
                                  ),
                                ),
                                Text(
                                  '${(settings.defaultMaskExpand * 100).round()}%',
                                  style: TextStyle(
                                    fontSize: 12.5,
                                    fontWeight: FontWeight.w700,
                                    color: cs.primary,
                                  ),
                                ),
                              ],
                            ),
                            Slider(
                              value: settings.defaultMaskExpand.clamp(
                                -0.25,
                                0.25,
                              ),
                              min: -0.25,
                              max: 0.25,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultMaskExpand': v}),
                            ),
                            _DefaultSliderRow(
                              label: 'Gaze / Eye Preserve',
                              value: settings.defaultGazePreserve,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultGazePreserve': v}),
                            ),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'HD Restore Enabled by Default',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              value: settings.defaultHdRestore,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultHdRestore': v}),
                            ),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'Keep Glasses & Hair by Default',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              value: settings.defaultKeepOcclusion,
                              onChanged: (v) =>
                                  onUpdateSettings({'defaultKeepOcclusion': v}),
                            ),
                            Align(
                              alignment: Alignment.centerRight,
                              child: TextButton.icon(
                                onPressed: () => onUpdateSettings({
                                  'defaultSkinMatch': 0.94,
                                  'defaultRelight': 0.85,
                                  'defaultFeather': 0.78,
                                  'defaultAntiMosaic': 0.65,
                                  'defaultRestoreStrength': 0.72,
                                  'defaultIdentityBlend': 1.0,
                                  'defaultMaskExpand': 0.0,
                                  'defaultGazePreserve': 0.0,
                                  'defaultHdRestore': true,
                                  'defaultKeepOcclusion': true,
                                }),
                                icon: const Icon(
                                  Icons.restart_alt_rounded,
                                  size: 17,
                                ),
                                label: const Text('Reset Defaults'),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
                ],

                // 8. Vault Privacy & Security (v0.13.0)
                if (showVaultSecurity) ...[
                  _SettingsSection(
                    key: _groupKeys[SettingsGroup.security],
                    title: 'Vault Privacy & Security',
                    subtitle: 'PIN and device lock',
                    icon: Icons.security_rounded,
                    group: SettingsGroup.security,
                    searching: _query.trim().isNotEmpty,
                    query: _query,
                    child: Card(
                      child: Column(
                        children: [
                          ListTile(
                            leading: Icon(Icons.pin_rounded, color: cs.primary),
                            title: const Text(
                              'Vault Passcode (PIN)',
                              style: TextStyle(
                                fontWeight: FontWeight.w700,
                                fontSize: 14,
                              ),
                            ),
                            subtitle: Text(
                              settings.vaultPinSet
                                  ? 'PIN Lock enabled'
                                  : 'Not configured',
                            ),
                            trailing: FilledButton.tonal(
                              onPressed: () => _configurePin(context),
                              child: Text(
                                settings.vaultPinSet ? 'Edit' : 'Set PIN',
                              ),
                            ),
                          ),
                          // Scope only matters once a PIN exists; offering a scope with no
                          // PIN would be a switch that does nothing.
                          if (settings.vaultPinSet) ...[
                            const Divider(height: 1),
                            SwitchListTile(
                              secondary: Icon(Icons.phonelink_lock_rounded, color: cs.primary),
                              title: const Text(
                                'Lock the whole app',
                                style: TextStyle(fontWeight: FontWeight.w600, fontSize: 13.8),
                              ),
                              subtitle: Text(
                                settings.lockScope == 'app'
                                    ? 'Every launch asks for the PIN. Settings are locked too.'
                                    : 'Only the Vault asks for the PIN. Every launch stays open.',
                                style: const TextStyle(fontSize: 11.6),
                              ),
                              value: settings.lockScope == 'app',
                              onChanged: (v) async {
                                await onUpdateSettings({'lockScope': v ? 'app' : 'vault'});
                                // The gate above this screen reads the same setting, so it
                                // takes effect on the next build without a restart.
                              },
                            ),
                            const Divider(height: 1),
                            SwitchListTile(
                              secondary: Icon(Icons.fingerprint_rounded, color: cs.primary),
                              title: const Text(
                                'Fingerprint shortcut',
                                style: TextStyle(fontWeight: FontWeight.w600, fontSize: 13.8),
                              ),
                              subtitle: const Text(
                                'Off by default. Your PIN always works, so a dirty sensor or a '
                                'new fingerprint can never lock you out.',
                                style: TextStyle(fontSize: 11.6),
                              ),
                              value: settings.vaultBiometricLock,
                              onChanged: (v) async {
                                await onUpdateSettings({'vaultBiometricLock': v});
                              },
                            ),
                          ],
                        ],
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
                ],

                // 9. Storage & Setup
                if (showStorage) ...[
                  _SettingsSection(
                    key: _groupKeys[SettingsGroup.housekeeping],
                    title: 'Storage & Setup',
                    subtitle: 'Cache, gallery and onboarding',
                    icon: Icons.cleaning_services_rounded,
                    group: SettingsGroup.housekeeping,
                    searching: _query.trim().isNotEmpty,
                    query: _query,
                    child: Card(
                      child: Column(
                        children: [
                          ListTile(
                            leading: Icon(
                              Icons.cached_rounded,
                              color: cs.primary,
                            ),
                            title: const Text(
                              'Preview Cache',
                              style: TextStyle(
                                fontWeight: FontWeight.w700,
                                fontSize: 14,
                              ),
                            ),
                            subtitle: Text(
                              '${_fmtBytes(models.previewCacheBytes)} temporary preview files',
                            ),
                            // Build 1.1.0.30c: one fixed width for every trailing control in
                            // this section, so the icon column lines up. A FilledButton and a
                            // TextButton have different intrinsic heights, which moved the
                            // leading icons off a shared axis row by row.
                            trailing: _TrailingSlot(child: FilledButton.tonal(
                              onPressed: () async {
                                final freed =
                                    await EngineBridge.clearPreviewCache();
                                onRefreshModels();
                                if (context.mounted) {
                                  ScaffoldMessenger.of(context).showSnackBar(
                                    SnackBar(
                                      content: Text(
                                        'Cleared ${_fmtBytes(freed)} cache',
                                      ),
                                    ),
                                  );
                                }
                              },
                              child: const Text('Clear'),
                            )),
                          ),
                          const Divider(height: 1),
                          const Divider(height: 24),
                          // The report comes first: knowing what is using space is the
                          // question this section is named after, and the buttons below are
                          // the answer to it.
                          const StorageReportCard(),
                          const Divider(height: 1),
                          const Divider(height: 24),
                          // Graduated from Lab: engine housekeeping is a Settings question,
                          // not an experiment.
                          const SetupStorageCard(),
                          ListTile(
                            leading: Icon(
                              Icons.lock_outline_rounded,
                              color: cs.primary,
                            ),
                            title: const Text(
                              'App Gallery Vault',
                              style: TextStyle(
                                fontWeight: FontWeight.w700,
                                fontSize: 14,
                              ),
                            ),
                            subtitle: const Text(
                              'Remove all stored photos, videos & partial clips',
                            ),
                            trailing: FilledButton.tonal(
                              style: FilledButton.styleFrom(
                                backgroundColor: cs.errorContainer,
                                foregroundColor: cs.onErrorContainer,
                              ),
                              // Was a single tap that deleted every photo, video and partial
                              // clip in the Vault, one row under a button that only clears
                              // temporary files. Irreversible needs its own confirm.
                              onPressed: () async {
                                final sure = await showDialog<bool>(
                                  context: context,
                                  builder: (ctx) => AlertDialog(
                                    title: const Text('Delete everything in the gallery?'),
                                    content: const Text(
                                      'Every saved photo, video and partial clip in the App '
                                      'Gallery will be removed. This cannot be undone.\n\n'
                                      'Your models and settings are not affected.',
                                    ),
                                    actions: [
                                      TextButton(
                                        onPressed: () => Navigator.pop(ctx, false),
                                        child: const Text('Cancel'),
                                      ),
                                      FilledButton(
                                        style: FilledButton.styleFrom(
                                          backgroundColor:
                                              Theme.of(ctx).colorScheme.error,
                                          foregroundColor:
                                              Theme.of(ctx).colorScheme.onError,
                                        ),
                                        onPressed: () => Navigator.pop(ctx, true),
                                        child: const Text('Delete all'),
                                      ),
                                    ],
                                  ),
                                );
                                if (sure != true) return;
                                final freed = await EngineBridge.clearVault();
                                if (context.mounted) {
                                  ScaffoldMessenger.of(context).showSnackBar(
                                    SnackBar(
                                      content: Text(
                                        'Cleared ${_fmtBytes(freed)} from App Gallery',
                                      ),
                                    ),
                                  );
                                }
                              },
                              child: const Text('Purge'),
                            ),
                          ),
                          const Divider(height: 1),
                          ListTile(
                            leading: Icon(
                              Icons.auto_stories_rounded,
                              color: cs.secondary,
                            ),
                            title: const Text(
                              'First-Launch Onboarding Guide',
                              style: TextStyle(
                                fontWeight: FontWeight.w700,
                                fontSize: 14,
                              ),
                            ),
                            subtitle: const Text(
                              'Re-open the 3-slide setup walkthrough',
                            ),
                            trailing: const Icon(Icons.chevron_right_rounded),
                            onTap: onOpenOnboarding,
                          ),
                        ],
                      ),
                    ),
                  ),
                  // The gap between two collapsed cards. Every other pair of sections already
                  // has 16; this pair had none, so Storage & Setup and Diagnostics sat hard
                  // against each other and read as one card with two headers. Matching the 16
                  // is the point - a spacer of a different size is the same bug, smaller.
                  // The owner has reported this exact collision more than once.
                  const SizedBox(height: 16),
                ],

                // Last: Diagnostics & Bug Reporting (least used, moved to the bottom on request)
                if (showDiagnostics) ...[
                  _SettingsSection(
                    title: 'Diagnostics & Bug Reporting',
                    subtitle: 'Network and local logs',
                    icon: Icons.bug_report_rounded,
                    group: SettingsGroup.housekeeping,
                    searching: _query.trim().isNotEmpty,
                    query: _query,
                    child: Column(
                      children: [
                        // Drift was here. It lists settings that have no effect, which is a
                        // useful thing for a developer to see and a poor thing to ship on a
                        // diagnostics page: it advertises the app's own dead switches. It
                        // lives in Lab now, where nothing is a promise.
                        Card(
                      child: Padding(
                        padding: const EdgeInsets.all(16),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'Wi-Fi Only Model Downloads',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              subtitle: const Text(
                                'Block cellular downloads in Models Hub',
                                style: TextStyle(fontSize: 11.5),
                              ),
                              value: settings.wifiOnlyDownloads,
                              onChanged: (v) =>
                                  onUpdateSettings({'wifiOnlyDownloads': v}),
                            ),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'Strict Offline Mode (Zero Network Lock)',
                                style: TextStyle(
                                  fontSize: 13.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                              subtitle: const Text(
                                'Zero background traffic always; blocks even manual Model Hub downloads',
                                style: TextStyle(fontSize: 11.5),
                              ),
                              value: settings.strictOfflineMode,
                              onChanged: (v) =>
                                  onUpdateSettings({'strictOfflineMode': v}),
                            ),
                            SwitchListTile(
                              contentPadding: EdgeInsets.zero,
                              title: const Text(
                                'Diagnostic Debug Logs',
                                style: TextStyle(
                                  fontWeight: FontWeight.w700,
                                  fontSize: 14,
                                ),
                              ),
                              subtitle: const Text(
                                'Turn on before reproducing a bug. Records timings and errors only, never images or faces.',
                                style: TextStyle(fontSize: 11.5),
                              ),
                              value: settings.debugLoggingEnabled,
                              onChanged: (v) =>
                                  onUpdateSettings({'debugLoggingEnabled': v}),
                            ),
                            const SizedBox(height: 8),
                            Row(
                              children: [
                                Expanded(
                                  child: FilledButton.tonalIcon(
                                    onPressed: () async {
                                      final res =
                                          await EngineBridge.getDebugLogs();
                                      if (!context.mounted) return;
                                      final txt = res['logs']?.toString() ?? '';
                                      showDialog(
                                        context: context,
                                        builder: (ctx) => AlertDialog(
                                          title: const Text(
                                            'Local Diagnostic Logs',
                                          ),
                                          content: SizedBox(
                                            width: double.maxFinite,
                                            height: 320,
                                            child: SingleChildScrollView(
                                              child: SelectableText(
                                                txt,
                                                style: const TextStyle(
                                                  fontFamily: 'monospace',
                                                  fontSize: 11,
                                                ),
                                              ),
                                            ),
                                          ),
                                          actions: [
                                            TextButton(
                                              onPressed: () async {
                                                await EngineBridge.clearDebugLogs();
                                                if (ctx.mounted) {
                                                  Navigator.pop(ctx);
                                                }
                                              },
                                              child: const Text('Clear'),
                                            ),
                                            FilledButton(
                                              onPressed: () =>
                                                  Navigator.pop(ctx),
                                              child: const Text('Close'),
                                            ),
                                          ],
                                        ),
                                      );
                                    },
                                    icon: const Icon(
                                      Icons.article_outlined,
                                      size: 17,
                                    ),
                                    label: const Text('View Logs'),
                                  ),
                                ),
                                const SizedBox(width: 10),
                                OutlinedButton.icon(
                                  onPressed: () async {
                                    await EngineBridge.clearDebugLogs();
                                    if (context.mounted) {
                                      ScaffoldMessenger.of(context)
                                          .showSnackBar(
                                            const SnackBar(
                                              content: Text(
                                                'Diagnostic logs cleared',
                                              ),
                                            ),
                                          );
                                    }
                                  },
                                  icon: const Icon(
                                    Icons.delete_sweep_rounded,
                                    size: 17,
                                  ),
                                  label: const Text('Clear'),
                                ),
                              ],
                            ),
                            const SizedBox(height: 10),
                            Text(
                              'Tip: About tab, top-right Bug icon, to send a report with these logs.',
                              style: TextStyle(
                                fontSize: 11.3,
                                color: cs.onSurfaceVariant,
                              ),
                            ),
                          ],
                        ),
                      ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(height: 16),
                ],

              ],
            ),
          ),
        ],
      ),
    );
  }
}

/// The five-group index at the top of Settings.
///
/// Why this and not tabs: a `TabBar` would split nine sections across five pages, so you could
/// no longer see that the export codecs and the studio defaults belong together without
/// switching pages. This is a scroller of chips that scrolls the one list to the right place -
/// it adds a map, it does not add a wall.
///
/// With a search query active it is hidden, because filtering has already done the narrowing
/// and a group index over three matching sections is noise.
class _SettingsGroupIndex extends StatelessWidget {
  final String query;
  final void Function(SettingsGroup) onJump;

  const _SettingsGroupIndex({required this.query, required this.onJump});

  static const Map<SettingsGroup, ({String label, IconData icon})> _meta = {
    SettingsGroup.lookAndFeel: (label: 'Look & feel', icon: Icons.palette_rounded),
    SettingsGroup.engine: (label: 'Engine', icon: Icons.memory_rounded),
    SettingsGroup.output: (label: 'Output', icon: Icons.save_alt_rounded),
    SettingsGroup.security: (label: 'Security', icon: Icons.shield_rounded),
    SettingsGroup.housekeeping: (label: 'Housekeeping', icon: Icons.cleaning_services_rounded),
  };

  @override
  Widget build(BuildContext context) {
    if (query.trim().isNotEmpty) return const SizedBox.shrink();
    final cs = Theme.of(context).colorScheme;
    return SizedBox(
      height: 40,
      child: SingleChildScrollView(
        scrollDirection: Axis.horizontal,
        physics: const BouncingScrollPhysics(),
        padding: const EdgeInsets.symmetric(horizontal: 16),
        // A Row, not a ListView: a horizontal ListView only builds the chips that fit, so on a
        // 380 px phone the fifth group did not exist at all - it could not be tapped, and a
        // test looking for it found nothing. Five chips are cheap enough to always build.
        child: Row(
        children: [
          // All five chips must exist even when the narrowest phone has to scroll the strip,
          // so the strip is a SingleChildScrollView over a Row of chips laid out lazily-none:
          // every chip is built, and a chip scrolled past the edge can still be tapped by a
          // test and reached by a thumb. A ListView here built only the visible chips, so the
          // fifth group simply did not exist on a 380 px screen.
          for (final g in SettingsGroup.values)
            Padding(
              padding: const EdgeInsets.only(right: 8),
              child: ActionChip(
                key: ValueKey('settings-group-${g.name}'),
                avatar: Icon(_meta[g]!.icon, size: 15, color: cs.primary),
                label: Text(_meta[g]!.label),
                labelStyle: const TextStyle(fontSize: 12.2, fontWeight: FontWeight.w600),
                onPressed: () => onJump(g),
              ),
            ),
        ],
        ),
      ),
    );
  }
}

/// The five groups the Settings tab is browsed by. Purely a reading order: the tab used to be
/// fifteen collapsible cards in source order, so the related ones were nowhere near each other.
/// Pins a row's trailing control to one width, so a card full of ListTiles has its icons on a
/// single vertical axis.
///
/// Why: the Storage section mixed FilledButton, TextButton and IconButton as trailing widgets.
/// Each has a different intrinsic height and a different width, so the leading icons - which are
/// meant to read as a column - stepped in and out row by row. Empty space on the right of a short
/// label is cheaper than a column that does not line up.
class _TrailingSlot extends StatelessWidget {
  const _TrailingSlot({required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      width: 104,
      child: Align(alignment: Alignment.centerRight, child: child),
    );
  }
}

enum SettingsGroup {
  /// Theme, fonts, appearance.
  lookAndFeel,

  /// Models, threads, pipeline, video engine defaults.
  engine,

  /// Export codecs, studio defaults.
  output,

  /// Vault, PIN, privacy.
  security,

  /// Storage, diagnostics, logs, onboarding.
  housekeeping,
}

class _SettingsSection extends StatelessWidget {
  final String title;
  final String subtitle;
  final IconData icon;
  final bool searching;
  final Widget child;
  /// Current search text, so the matching part of the header can be highlighted.
  final String query;

  /// Which of the five groups this section belongs to on the Index page. Sections are declared
  /// in the order they were written rather than the order they are useful in, which is why
  /// "Fonts" sat between the theme and the neural pipeline but "Diagnostics" was last.
  ///
  /// This is a *sort key, not a layout change*: every section keeps its own id, its own
  /// ExpansionTile key and its own children, so nothing about what a section does or stores
  /// moves. The existing keys are what keep the owner's tuning from resetting.
  final SettingsGroup group;

  const _SettingsSection({
    super.key,
    required this.title,
    required this.subtitle,
    required this.icon,
    required this.searching,
    required this.child,
    this.query = '',
    this.group = SettingsGroup.lookAndFeel,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Card(
      // clipBehaviour is load-bearing: ExpansionTile paints its children behind the card's
      // rounded corners, and without clipping the expanded body shows square corners poking
      // out of the card, which reads as a second card behind the first.
      clipBehavior: Clip.antiAlias,
      child: ExpansionTile(
        key: ValueKey('settings-$title-$searching'),
        initiallyExpanded: searching,
        // No divider lines. ExpansionTile draws top and bottom borders by default and inside
        // a Card they read as stray rules floating outside the card outline — the "line above
        // and below every section" complaint. The theme also sets Border() , this is belt and
        // braces because a local shape overrides the theme.
        shape: const Border(),
        collapsedShape: const Border(),
        tilePadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
        leading: Container(
          padding: const EdgeInsets.all(9),
          decoration: BoxDecoration(
            color: cs.primaryContainer,
            borderRadius: BorderRadius.circular(11),
          ),
          child: Icon(icon, color: cs.onPrimaryContainer, size: 20),
        ),
        title: HighlightedText(
          title,
          query: query,
          style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 15),
        ),
        subtitle: HighlightedText(
          subtitle,
          query: query,
          style: TextStyle(
            fontSize: 12.5,
            height: 1.35,
            color: cs.onSurfaceVariant,
          ),
        ),
        childrenPadding: const EdgeInsets.fromLTRB(10, 0, 10, 10),
        // Opening a section near the bottom of the list left its body mostly off-screen, so
        // it looked like the tap did nothing. Align the section to the top of the viewport
        // when it expands.
        onExpansionChanged: (expanded) {
          if (!expanded) return;
          Scrollable.ensureVisible(
            context,
            alignment: 0.0,
            duration: const Duration(milliseconds: 180),
            curve: Curves.easeOut,
          );
        },
        children: [child],
      ),
    );
  }
}

class _ModelPickerRow extends StatelessWidget {
  final String label;
  final String value;
  final List<(String, String)> options;
  final ValueChanged<String> onChanged;

  const _ModelPickerRow({
    required this.label,
    required this.value,
    required this.options,
    required this.onChanged,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final current = options.any((o) => o.$1 == value)
        ? value
        : options.first.$1;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          label,
          style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13.5),
        ),
        DropdownButton<String>(
          isExpanded: true,
          value: current,
          underline: const SizedBox.shrink(),
          borderRadius: BorderRadius.circular(12),
          dropdownColor: cs.surfaceContainerHigh,
          items: options
              .map(
                (o) => DropdownMenuItem(
                  value: o.$1,
                  child: Text(
                    o.$2,
                    style: const TextStyle(
                      fontSize: 13,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
              )
              .toList(),
          onChanged: (v) {
            if (v != null) onChanged(v);
          },
        ),
      ],
    );
  }
}

class _DefaultSliderRow extends StatelessWidget {
  final String label;
  final double value;
  final double min;
  final ValueChanged<double> onChanged;

  const _DefaultSliderRow({
    required this.label,
    required this.value,
    this.min = 0.0,
    required this.onChanged,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Column(
      children: [
        Row(
          children: [
            Expanded(
              child: Text(
                label,
                style: const TextStyle(
                  fontSize: 13,
                  fontWeight: FontWeight.w600,
                ),
              ),
            ),
            Text(
              '${(value * 100).round()}%',
              style: TextStyle(
                fontSize: 12.5,
                fontWeight: FontWeight.w700,
                color: cs.primary,
              ),
            ),
          ],
        ),
        Slider(
          value: value.clamp(min, 1.0),
          min: min,
          max: 1.0,
          onChanged: onChanged,
        ),
      ],
    );
  }
}

/// Renders [text] with every case-insensitive occurrence of [query] highlighted.
///
/// Settings search already filtered the page but gave no clue *why* a row survived, which is
/// confusing when the match is in a section subtitle rather than the title. This makes the
/// match visible. It deliberately does no regex work of its own beyond lower-cased substring
/// search, so a query containing brackets or backslashes cannot break it.
class HighlightedText extends StatelessWidget {
  final String text;
  final String query;
  final TextStyle? style;
  final int? maxLines;
  final TextOverflow? overflow;

  const HighlightedText(
    this.text, {
    super.key,
    required this.query,
    this.style,
    this.maxLines,
    this.overflow,
  });

  @override
  Widget build(BuildContext context) {
    final q = query.trim().toLowerCase();
    if (q.isEmpty) {
      return Text(text, style: style, maxLines: maxLines, overflow: overflow);
    }
    final cs = Theme.of(context).colorScheme;
    final lower = text.toLowerCase();
    final spans = <TextSpan>[];
    var start = 0;
    while (true) {
      final hit = lower.indexOf(q, start);
      if (hit < 0) {
        spans.add(TextSpan(text: text.substring(start)));
        break;
      }
      if (hit > start) spans.add(TextSpan(text: text.substring(start, hit)));
      spans.add(TextSpan(
        text: text.substring(hit, hit + q.length),
        style: TextStyle(
          fontWeight: FontWeight.w900,
          color: cs.primary,
          backgroundColor: cs.primary.withValues(alpha: 0.16),
        ),
      ));
      start = hit + q.length;
    }
    return Text.rich(
      TextSpan(style: style, children: spans),
      maxLines: maxLines,
      overflow: overflow ?? TextOverflow.clip,
    );
  }
}
