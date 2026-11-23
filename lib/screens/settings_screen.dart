import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';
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
  String _query = '';

  @override
  void dispose() {
    _searchCtrl.dispose();
    super.dispose();
  }

  bool _matches(String keywords) {
    final q = _query.trim().toLowerCase();
    if (q.isEmpty) return true;
    return keywords.toLowerCase().contains(q);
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
        title: Text(widget.settings.vaultPinSet ? 'Update or Remove Vault PIN' : 'Set Vault PIN'),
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
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Cancel')),
          if (widget.settings.vaultPinSet)
            TextButton(
              onPressed: () => Navigator.pop(ctx, ''),
              child: const Text('Disable PIN'),
            ),
          FilledButton(onPressed: () => Navigator.pop(ctx, ctrl.text.trim()), child: const Text('Save')),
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
        SnackBar(content: Text(res.isEmpty ? 'Vault PIN removed' : 'Vault PIN updated')),
      );
    }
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

    final showPower = _matches('power thermal eco balanced max turbo ort cache nnapi big core pinning battery wifi download');
    final showAppearance = _matches('appearance theme mode dark light obsidian accent color material you palette');
    final showFonts = _matches('typography font family plus jakarta poppins space grotesk outfit inter');
    final showPipeline = _matches('neural pipeline performance swapper masker restorer hififace hyperswap simswap xseg bisenet gfpgan gpen threads preview resolution');
    final showCodecs = _matches('photo video export codec png jpeg quality h264 hevc h265 bitrate mbps');
    final showStudioDefaults = _matches('default studio parameters anti mosaic identity blend skin color match 3d relight feather hd restore mask expand gaze eye preserve occlusion');
    final showVideoDefaults = _matches('video engine defaults adaptive neural turbo 3d experimental keyframe interval resolution fps cap live preview metrics face recognition partial auto ducking bgm');
    final showDiagnostics = _matches('diagnostics debug logs bug report offline zero network privacy');
    final showVaultSecurity = _matches('vault privacy security pin passcode biometric fingerprint device lock');
    final showStorage = _matches('storage setup preview cache clear app gallery purge onboarding walkthrough');
    final anyMatch = showPower || showAppearance || showFonts || showPipeline || showCodecs || showStudioDefaults || showVideoDefaults || showDiagnostics || showVaultSecurity || showStorage;

    return Scaffold(
      appBar: AppBar(title: const Text('Settings')),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
        children: [
          TextField(
            controller: _searchCtrl,
            onChanged: (v) => setState(() => _query = v),
            decoration: InputDecoration(
              hintText: 'Search settings (e.g. PIN, HEVC, NNAPI, Feather, Font)...',
              prefixIcon: const Icon(Icons.search_rounded, size: 20),
              suffixIcon: _query.isNotEmpty
                  ? IconButton(
                      icon: const Icon(Icons.close_rounded, size: 18),
                      onPressed: () {
                        _searchCtrl.clear();
                        setState(() => _query = '');
                      },
                    )
                  : null,
              isDense: true,
              contentPadding: const EdgeInsets.symmetric(vertical: 10),
              border: OutlineInputBorder(borderRadius: BorderRadius.circular(14)),
            ),
          ),
          const SizedBox(height: 14),
          if (!anyMatch)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 40),
              child: Center(
                child: Text(
                  'No settings match "$_query"',
                  style: TextStyle(color: cs.onSurfaceVariant, fontWeight: FontWeight.w600),
                ),
              ),
            ),
          // 1. Power & Thermal Profile (v0.13.0)
          if (showPower) ...[
          _SectionTitle(title: 'Power & Thermal Profile', icon: Icons.bolt_rounded),
          const SizedBox(height: 8),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  SegmentedButton<String>(
                    segments: const [
                      ButtonSegment(value: 'eco', icon: Icon(Icons.eco_rounded, size: 16), label: Text('Eco')),
                      ButtonSegment(value: 'balanced', icon: Icon(Icons.balance_rounded, size: 16), label: Text('Balanced')),
                      ButtonSegment(value: 'max_turbo', icon: Icon(Icons.rocket_launch_rounded, size: 16), label: Text('Max Turbo')),
                    ],
                    selected: {settings.powerProfile},
                    onSelectionChanged: (s) => onUpdateSettings({'powerProfile': s.first}),
                  ),
                  const SizedBox(height: 10),
                  Text(
                    switch (settings.powerProfile) {
                      'eco' => 'Eco: 2 threads, 960px preview, 720p/15fps/k=4 video, cool thermals & battery saver.',
                      'max_turbo' => 'Max Turbo: 6 threads, 1440px preview, 1080p/24fps/k=2 video, big-core pinning & .ort cache.',
                      _ => 'Balanced: 4 threads, 1280px preview, 720p/24fps/k=3 video, thermal & battery protection.',
                    },
                    style: TextStyle(fontSize: 11.8, color: cs.onSurfaceVariant),
                  ),
                  const SizedBox(height: 6),
                  Text(
                    'Active Backend: ${models.capabilities.executionMode}',
                    style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700, color: cs.primary),
                  ),
                  const Divider(height: 20),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('ORT Compiled Model Cache (.ort)', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    subtitle: const Text('Faster model warm-up on repeat launches', style: TextStyle(fontSize: 11.5)),
                    value: settings.useOrtCache,
                    onChanged: (v) => onUpdateSettings({'useOrtCache': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('NNAPI Hardware Acceleration (FP16)', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    subtitle: const Text('Runs supported ops on NPU/DSP; auto-falls back to XNNPACK if unsupported', style: TextStyle(fontSize: 11.5)),
                    value: settings.useNnapi,
                    onChanged: (v) => onUpdateSettings({'useNnapi': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Big-Core Thread Pinning', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    subtitle: const Text('Keep neural workers on prime/big ARM64 cores', style: TextStyle(fontSize: 11.5)),
                    value: settings.bigCorePinning,
                    onChanged: (v) => onUpdateSettings({'bigCorePinning': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Thermal Throttle Guard', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    subtitle: const Text('Increases keyframe skip automatically if device temp ≥ 43.5°C', style: TextStyle(fontSize: 11.5)),
                    value: settings.thermalGuard,
                    onChanged: (v) => onUpdateSettings({'thermalGuard': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Low Battery Guard (≤10%)', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    subtitle: const Text('Automatically throttles heavy video passes on critically low battery', style: TextStyle(fontSize: 11.5)),
                    value: settings.batteryGuard,
                    onChanged: (v) => onUpdateSettings({'batteryGuard': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Wi-Fi Only Model Downloads', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    subtitle: const Text('Block cellular downloads in Models Hub', style: TextStyle(fontSize: 11.5)),
                    value: settings.wifiOnlyDownloads,
                    onChanged: (v) => onUpdateSettings({'wifiOnlyDownloads': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Strict Offline Mode (Zero Network Lock)', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    subtitle: const Text('Zero background traffic always; blocks even manual Model Hub downloads', style: TextStyle(fontSize: 11.5)),
                    value: settings.strictOfflineMode,
                    onChanged: (v) => onUpdateSettings({'strictOfflineMode': v}),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          ],

          // 2. Appearance: Theme & Accents
          if (showAppearance) ...[
          _SectionTitle(title: 'Appearance & Theme', icon: Icons.palette_rounded),
          const SizedBox(height: 8),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      const Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text('Theme Mode', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14.5)),
                            SizedBox(height: 2),
                            Text('Choose Dark Obsidian or Crisp Light surface', style: TextStyle(fontSize: 12)),
                          ],
                        ),
                      ),
                      SegmentedButton<String>(
                        segments: const [
                          ButtonSegment(value: 'dark', icon: Icon(Icons.dark_mode_rounded, size: 17), label: Text('Dark')),
                          ButtonSegment(value: 'light', icon: Icon(Icons.light_mode_rounded, size: 17), label: Text('Light')),
                        ],
                        selected: {isDark ? 'dark' : 'light'},
                        onSelectionChanged: (s) => onUpdateSettings({'themeMode': s.first}),
                      ),
                    ],
                  ),
                  const SizedBox(height: 16),
                  const Text('App-Wide Accent Color', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5)),
                  const SizedBox(height: 10),
                  Wrap(
                    spacing: 10,
                    runSpacing: 10,
                    children: AppTheme.accents.map((acc) {
                      final color = (acc.id == 'dynamic' && dynamicSeed != null) ? dynamicSeed : acc.color;
                      final selected = settings.accentId == acc.id;
                      return GestureDetector(
                        onTap: () => onUpdateSettings({'accentId': acc.id}),
                        child: Container(
                          padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 7),
                          decoration: BoxDecoration(
                            borderRadius: BorderRadius.circular(12),
                            color: selected ? color.withValues(alpha: 0.18) : cs.surfaceContainerHigh,
                            border: Border.all(
                              color: selected ? color : cs.outlineVariant.withValues(alpha: 0.6),
                              width: selected ? 1.6 : 1,
                            ),
                          ),
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Container(
                                width: 14,
                                height: 14,
                                decoration: BoxDecoration(color: color, shape: BoxShape.circle),
                                child: selected
                                    ? const Icon(Icons.check_rounded, size: 10, color: Colors.white)
                                    : null,
                              ),
                              const SizedBox(width: 7),
                              Text(
                                acc.label,
                                style: TextStyle(
                                  fontSize: 12.2,
                                  fontWeight: selected ? FontWeight.w700 : FontWeight.w500,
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
          const SizedBox(height: 16),
          ],

          // 3. App-Wide Typography
          if (showFonts) ...[
          _SectionTitle(title: 'Typography (Offline Bundled Fonts)', icon: Icons.font_download_rounded),
          const SizedBox(height: 8),
          Card(
            child: Column(
              children: AppTheme.fonts.map((f) {
                final selected = settings.fontId == f.id;
                return ListTile(
                  onTap: () => onUpdateSettings({'fontId': f.id}),
                  leading: Icon(
                    selected ? Icons.radio_button_checked_rounded : Icons.radio_button_off_rounded,
                    color: selected ? cs.primary : cs.onSurfaceVariant,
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
                    style: TextStyle(fontFamily: f.fontFamily, fontSize: 12),
                  ),
                );
              }).toList(),
            ),
          ),
          const SizedBox(height: 16),
          ],

          // 4. Neural Pipeline & Performance
          if (showPipeline) ...[
          _SectionTitle(title: 'Neural Pipeline & Performance', icon: Icons.tune_rounded),
          const SizedBox(height: 8),
          Card(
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
                    onChanged: (v) => onUpdateSettings({'activeSwapper': v}),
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
                    onChanged: (v) => onUpdateSettings({'activeMasker': v}),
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
                    onChanged: (v) => onUpdateSettings({'activeRestorer': v}),
                  ),
                  const Divider(height: 24),
                  Row(
                    children: [
                      const Expanded(
                        child: Text('ONNX CPU / XNNPACK Threads', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5)),
                      ),
                      Text('${settings.onnxThreads} threads', style: TextStyle(fontWeight: FontWeight.w700, color: cs.primary)),
                    ],
                  ),
                  Slider(
                    value: settings.onnxThreads.toDouble().clamp(2, 6),
                    min: 2,
                    max: 6,
                    divisions: 4,
                    onChanged: (v) => onUpdateSettings({'onnxThreads': v.round()}),
                  ),
                  const SizedBox(height: 6),
                  const Text('Working Preview Resolution', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5)),
                  const SizedBox(height: 8),
                  SegmentedButton<int>(
                    segments: const [
                      ButtonSegment(value: 960, label: Text('960px Fast')),
                      ButtonSegment(value: 1280, label: Text('1280px')),
                      ButtonSegment(value: 1440, label: Text('1440px HQ')),
                    ],
                    selected: {
                      [960, 1280, 1440].contains(settings.previewMaxSide) ? settings.previewMaxSide : 1280
                    },
                    onSelectionChanged: (s) => onUpdateSettings({'previewMaxSide': s.first}),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          ],

          // 5. Export Format & Video Codec
          if (showCodecs) ...[
          _SectionTitle(title: 'Photo & Video Export Codecs', icon: Icons.save_alt_rounded),
          const SizedBox(height: 8),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      const Expanded(
                        child: Text('Photo Export', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                      ),
                      SegmentedButton<String>(
                        segments: const [
                          ButtonSegment(value: 'png', label: Text('PNG Lossless')),
                          ButtonSegment(value: 'jpeg', label: Text('JPEG')),
                        ],
                        selected: {settings.exportFormat},
                        onSelectionChanged: (s) => onUpdateSettings({'exportFormat': s.first}),
                      ),
                    ],
                  ),
                  if (settings.exportFormat == 'jpeg') ...[
                    const SizedBox(height: 12),
                    Row(
                      children: [
                        const Expanded(child: Text('JPEG Quality', style: TextStyle(fontWeight: FontWeight.w600))),
                        Text('${settings.exportJpegQuality}%', style: TextStyle(fontWeight: FontWeight.w700, color: cs.primary)),
                      ],
                    ),
                    Slider(
                      value: settings.exportJpegQuality.toDouble().clamp(80, 100),
                      min: 80,
                      max: 100,
                      divisions: 20,
                      onChanged: (v) => onUpdateSettings({'exportJpegQuality': v.round()}),
                    ),
                  ],
                  const Divider(height: 20),
                  Row(
                    children: [
                      const Expanded(
                        child: Text('Video Codec', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                      ),
                      SegmentedButton<String>(
                        segments: const [
                          ButtonSegment(value: 'h264', label: Text('H.264 AVC')),
                          ButtonSegment(value: 'hevc', label: Text('H.265 HEVC')),
                        ],
                        selected: {settings.videoCodec},
                        onSelectionChanged: (s) => onUpdateSettings({'videoCodec': s.first}),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  Row(
                    children: [
                      const Expanded(child: Text('Video Target Bitrate', style: TextStyle(fontWeight: FontWeight.w600))),
                      Text('${settings.videoBitrateMbps} Mbps', style: TextStyle(fontWeight: FontWeight.w700, color: cs.primary)),
                    ],
                  ),
                  Slider(
                    value: settings.videoBitrateMbps.toDouble().clamp(4, 24),
                    min: 4,
                    max: 24,
                    divisions: 10,
                    onChanged: (v) => onUpdateSettings({'videoBitrateMbps': v.round()}),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          ],

          // 6. Default Studio Tuning
          if (showStudioDefaults) ...[
          _SectionTitle(title: 'Default Studio Parameters', icon: Icons.display_settings_rounded),
          const SizedBox(height: 8),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                children: [
                  _DefaultSliderRow(
                    label: 'Anti-Mosaic Smoothing',
                    value: settings.defaultAntiMosaic,
                    onChanged: (v) => onUpdateSettings({'defaultAntiMosaic': v}),
                  ),
                  _DefaultSliderRow(
                    label: 'Identity Blend',
                    value: settings.defaultIdentityBlend,
                    min: 0.35,
                    onChanged: (v) => onUpdateSettings({'defaultIdentityBlend': v}),
                  ),
                  _DefaultSliderRow(
                    label: 'Skin Color Match',
                    value: settings.defaultSkinMatch,
                    onChanged: (v) => onUpdateSettings({'defaultSkinMatch': v}),
                  ),
                  _DefaultSliderRow(
                    label: '3D Relight Match',
                    value: settings.defaultRelight,
                    onChanged: (v) => onUpdateSettings({'defaultRelight': v}),
                  ),
                  _DefaultSliderRow(
                    label: 'Edge Feather',
                    value: settings.defaultFeather,
                    min: 0.15,
                    onChanged: (v) => onUpdateSettings({'defaultFeather': v}),
                  ),
                  _DefaultSliderRow(
                    label: 'HD Restore Blend',
                    value: settings.defaultRestoreStrength,
                    onChanged: (v) => onUpdateSettings({'defaultRestoreStrength': v}),
                  ),
                  Row(
                    children: [
                      const Expanded(child: Text('Mask Expand / Shrink', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600))),
                      Text(
                        '${(settings.defaultMaskExpand * 100).round()}%',
                        style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: cs.primary),
                      ),
                    ],
                  ),
                  Slider(
                    value: settings.defaultMaskExpand.clamp(-0.25, 0.25),
                    min: -0.25,
                    max: 0.25,
                    onChanged: (v) => onUpdateSettings({'defaultMaskExpand': v}),
                  ),
                  _DefaultSliderRow(
                    label: 'Gaze / Eye Preserve',
                    value: settings.defaultGazePreserve,
                    onChanged: (v) => onUpdateSettings({'defaultGazePreserve': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('HD Restore Enabled by Default', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    value: settings.defaultHdRestore,
                    onChanged: (v) => onUpdateSettings({'defaultHdRestore': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Keep Glasses & Hair by Default', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    value: settings.defaultKeepOcclusion,
                    onChanged: (v) => onUpdateSettings({'defaultKeepOcclusion': v}),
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
                      icon: const Icon(Icons.restart_alt_rounded, size: 17),
                      label: const Text('Reset Defaults'),
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          ],

          // 7. Video Engine Defaults
          if (showVideoDefaults) ...[
          _SectionTitle(title: 'Video Engine Defaults', icon: Icons.movie_creation_rounded),
          const SizedBox(height: 8),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Text('Default Video Mode', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 13.5)),
                  const SizedBox(height: 8),
                  SegmentedButton<String>(
                    segments: const [
                      ButtonSegment(value: 'adaptive_neural', label: Text('Adaptive Neural')),
                      ButtonSegment(value: 'turbo_3d', label: Text('Turbo 3D (WIP)')),
                    ],
                    selected: {settings.defaultVideoMode},
                    onSelectionChanged: (s) => onUpdateSettings({'defaultVideoMode': s.first}),
                  ),
                  if (settings.defaultVideoMode == 'turbo_3d') ...[
                    const SizedBox(height: 6),
                    Text(
                      'Turbo 3D is Experimental / Work-in-Progress. Use Adaptive Neural for best realism.',
                      style: TextStyle(fontSize: 11.2, color: cs.tertiary),
                    ),
                  ],
                  const SizedBox(height: 12),
                  Row(
                    children: [
                      const Expanded(child: Text('Default Keyframe Interval', style: TextStyle(fontWeight: FontWeight.w600))),
                      Text('${settings.defaultVideoKeyframe} frames', style: TextStyle(fontWeight: FontWeight.w700, color: cs.primary)),
                    ],
                  ),
                  Slider(
                    value: settings.defaultVideoKeyframe.toDouble().clamp(1, 6),
                    min: 1,
                    max: 6,
                    divisions: 5,
                    onChanged: (v) => onUpdateSettings({'defaultVideoKeyframe': v.round()}),
                  ),
                  Wrap(
                    spacing: 8,
                    children: [
                      for (final r in [720, 1080, 1920])
                        ChoiceChip(
                          label: Text(r == 1920 ? 'Original' : '${r}p'),
                          selected: settings.defaultVideoResolution == r,
                          onSelected: (_) => onUpdateSettings({'defaultVideoResolution': r}),
                        ),
                      for (final f in [15, 24, 0])
                        ChoiceChip(
                          label: Text(f == 0 ? 'Orig FPS' : '$f fps'),
                          selected: settings.defaultVideoFpsCap == f,
                          onSelected: (_) => onUpdateSettings({'defaultVideoFpsCap': f}),
                        ),
                    ],
                  ),
                  const SizedBox(height: 6),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Live Preview While Rendering', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    value: settings.defaultVideoLivePreview,
                    onChanged: (v) => onUpdateSettings({'defaultVideoLivePreview': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Show Live Metrics & Logic', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    value: settings.defaultVideoShowMetrics,
                    onChanged: (v) => onUpdateSettings({'defaultVideoShowMetrics': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Face Recognition Metric by Default', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    value: settings.defaultVideoFaceRecMetric,
                    onChanged: (v) => onUpdateSettings({'defaultVideoFaceRecMetric': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Keep Partial Video on Cancel', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    subtitle: const Text('Finalizes half-rendered MP4 into App Gallery', style: TextStyle(fontSize: 11.5)),
                    value: settings.autoSavePartialVideo,
                    onChanged: (v) => onUpdateSettings({'autoSavePartialVideo': v}),
                  ),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('BGM Auto-Ducking by Default', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600)),
                    value: settings.defaultAudioDucking,
                    onChanged: (v) => onUpdateSettings({'defaultAudioDucking': v}),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          ],

          // 8. Diagnostics & Bug Reporting
          if (showDiagnostics) ...[
          _SectionTitle(title: 'Diagnostics & Bug Reporting', icon: Icons.bug_report_rounded),
          const SizedBox(height: 8),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Diagnostic Debug Logs', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                    subtitle: const Text(
                      'Turn ON before reproducing a bug to record local engine timings & errors (no images or faces are ever logged).',
                      style: TextStyle(fontSize: 11.5),
                    ),
                    value: settings.debugLoggingEnabled,
                    onChanged: (v) => onUpdateSettings({'debugLoggingEnabled': v}),
                  ),
                  const SizedBox(height: 8),
                  Row(
                    children: [
                      Expanded(
                        child: FilledButton.tonalIcon(
                          onPressed: () async {
                            final res = await EngineBridge.getDebugLogs();
                            if (!context.mounted) return;
                            final txt = res['logs']?.toString() ?? '';
                            showDialog(
                              context: context,
                              builder: (ctx) => AlertDialog(
                                title: const Text('Local Diagnostic Logs'),
                                content: SizedBox(
                                  width: double.maxFinite,
                                  height: 320,
                                  child: SingleChildScrollView(
                                    child: SelectableText(
                                      txt,
                                      style: const TextStyle(fontFamily: 'monospace', fontSize: 11),
                                    ),
                                  ),
                                ),
                                actions: [
                                  TextButton(
                                    onPressed: () async {
                                      await EngineBridge.clearDebugLogs();
                                      if (ctx.mounted) Navigator.pop(ctx);
                                    },
                                    child: const Text('Clear'),
                                  ),
                                  FilledButton(
                                    onPressed: () => Navigator.pop(ctx),
                                    child: const Text('Close'),
                                  ),
                                ],
                              ),
                            );
                          },
                          icon: const Icon(Icons.article_outlined, size: 17),
                          label: const Text('View Logs'),
                        ),
                      ),
                      const SizedBox(width: 10),
                      OutlinedButton.icon(
                        onPressed: () async {
                          await EngineBridge.clearDebugLogs();
                          if (context.mounted) {
                            ScaffoldMessenger.of(context).showSnackBar(
                              const SnackBar(content: Text('Diagnostic logs cleared')),
                            );
                          }
                        },
                        icon: const Icon(Icons.delete_sweep_rounded, size: 17),
                        label: const Text('Clear'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Text(
                    'Tip: Open the About tab and tap the top-right Bug icon to compose a bug report with your local logs attached.',
                    style: TextStyle(fontSize: 11.3, color: cs.onSurfaceVariant),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 16),
          ],

          // 8. Vault Privacy & Security (v0.13.0)
          if (showVaultSecurity) ...[
          _SectionTitle(title: 'Vault Privacy & Security', icon: Icons.security_rounded),
          const SizedBox(height: 8),
          Card(
            child: Column(
              children: [
                ListTile(
                  leading: Icon(Icons.pin_rounded, color: cs.primary),
                  title: const Text('Vault Passcode (PIN)', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                  subtitle: Text(settings.vaultPinSet ? 'PIN Lock enabled' : 'Not configured'),
                  trailing: FilledButton.tonal(
                    onPressed: () => _configurePin(context),
                    child: Text(settings.vaultPinSet ? 'Edit' : 'Set PIN'),
                  ),
                ),
                const Divider(height: 1),
                SwitchListTile(
                  secondary: Icon(Icons.fingerprint_rounded, color: cs.primary),
                  title: const Text('Biometric / Device Lock', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                  subtitle: const Text('Require fingerprint or device unlock to open Vault', style: TextStyle(fontSize: 11.5)),
                  value: settings.biometricLock,
                  onChanged: (v) => onUpdateSettings({'biometricLock': v}),
                ),
              ],
            ),
          ),
          const SizedBox(height: 16),
          ],

          // 9. Storage & Setup
          if (showStorage) ...[
          _SectionTitle(title: 'Storage & Setup', icon: Icons.cleaning_services_rounded),
          const SizedBox(height: 8),
          Card(
            child: Column(
              children: [
                ListTile(
                  leading: Icon(Icons.cached_rounded, color: cs.primary),
                  title: const Text('Preview Cache', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                  subtitle: Text('${_fmtBytes(models.previewCacheBytes)} temporary preview files'),
                  trailing: FilledButton.tonal(
                    onPressed: () async {
                      final freed = await EngineBridge.clearPreviewCache();
                      onRefreshModels();
                      if (context.mounted) {
                        ScaffoldMessenger.of(context).showSnackBar(
                          SnackBar(content: Text('Cleared ${_fmtBytes(freed)} cache')),
                        );
                      }
                    },
                    child: const Text('Clear'),
                  ),
                ),
                const Divider(height: 1),
                ListTile(
                  leading: Icon(Icons.lock_outline_rounded, color: cs.primary),
                  title: const Text('App Gallery Vault', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                  subtitle: const Text('Remove all stored photos, videos & partial clips'),
                  trailing: FilledButton.tonal(
                    onPressed: () async {
                      final freed = await EngineBridge.clearVault();
                      if (context.mounted) {
                        ScaffoldMessenger.of(context).showSnackBar(
                          SnackBar(content: Text('Cleared ${_fmtBytes(freed)} from App Gallery')),
                        );
                      }
                    },
                    child: const Text('Purge'),
                  ),
                ),
                const Divider(height: 1),
                ListTile(
                  leading: Icon(Icons.auto_stories_rounded, color: cs.secondary),
                  title: const Text('First-Launch Onboarding Guide', style: TextStyle(fontWeight: FontWeight.w700, fontSize: 14)),
                  subtitle: const Text('Re-open the 3-slide setup walkthrough'),
                  trailing: const Icon(Icons.chevron_right_rounded),
                  onTap: onOpenOnboarding,
                ),
              ],
            ),
          ),
          ],
        ],
      ),
    );
  }
}

class _SectionTitle extends StatelessWidget {
  final String title;
  final IconData icon;
  const _SectionTitle({required this.title, required this.icon});

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Row(
      children: [
        Icon(icon, size: 17, color: cs.primary),
        const SizedBox(width: 8),
        Text(
          title,
          style: TextStyle(fontSize: 13, fontWeight: FontWeight.w800, color: cs.primary, letterSpacing: 0.2),
        ),
      ],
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
    final current = options.any((o) => o.$1 == value) ? value : options.first.$1;
    return Row(
      children: [
        Expanded(
          child: Text(label, style: const TextStyle(fontWeight: FontWeight.w600, fontSize: 13.5)),
        ),
        DropdownButton<String>(
          value: current,
          underline: const SizedBox.shrink(),
          borderRadius: BorderRadius.circular(12),
          dropdownColor: cs.surfaceContainerHigh,
          items: options
              .map((o) => DropdownMenuItem(
                    value: o.$1,
                    child: Text(o.$2, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                  ))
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
            Expanded(child: Text(label, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600))),
            Text(
              '${(value * 100).round()}%',
              style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700, color: cs.primary),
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
