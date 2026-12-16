import 'package:material_ui/material_ui.dart';

import '../services/engine_bridge.dart';
import '../model_credits.dart';

class AboutScreen extends StatefulWidget {
  const AboutScreen({super.key});

  @override
  State<AboutScreen> createState() => _AboutScreenState();
}

class _AboutScreenState extends State<AboutScreen> {
  /// Files that actually ship in assets/licenses/. The native reader holds the same
  /// allowlist, so this list cannot drift into pointing at something that is not there.
  static const _legalFiles = <(String, String)>[
    ('THIRD_PARTY_NOTICES.txt', 'Third-party notices'),
    ('MODEL_LICENCES.txt', 'Model licences'),
    ('GPL-3.0.txt', 'GPL-3.0'),
    ('OpenRAIL-M.txt', 'OpenRAIL-M'),
    ('V2-Swap-Apache-2.0.txt', 'V2 Apache-2.0'),
    ('V2-Swap-NOTICE.txt', 'V2 NOTICE'),
    // One entry per font family the app actually bundles. Twelve fonts ship; every one is
    // SIL OFL-1.1 and every one needs its notice reachable from here, not just the three
    // that happened to be there first.
    ('inter-OFL.txt', 'Inter'),
    ('lato-OFL.txt', 'Lato'),
    ('nunito-OFL.txt', 'Nunito'),
    ('jetbrainsmono-OFL.txt', 'JetBrains Mono'),
    ('outfit-OFL.txt', 'Outfit'),
    ('plusjakartasans-OFL.txt', 'Plus Jakarta Sans'),
    ('poppins-OFL.txt', 'Poppins'),
    ('spacegrotesk-OFL.txt', 'Space Grotesk'),
  ];

  Future<void> _openLegal(ColorScheme cs, String file) async {
    String text;
    try {
      text = await EngineBridge.readLegalText(file);
    } catch (e) {
      if (!mounted) return;
      text = 'Could not read $file.\n\n$e';
    }
    if (!mounted) return;
    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (ctx) => DraggableScrollableSheet(
        expand: false,
        initialChildSize: 0.85,
        maxChildSize: 0.95,
        builder: (ctx, ctrl) => ListView(
          controller: ctrl,
          padding: const EdgeInsets.fromLTRB(16, 0, 16, 24),
          children: [
            Text(
              _legalFiles.firstWhere((f) => f.$1 == file, orElse: () => (file, file)).$2,
              style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
            ),
            const SizedBox(height: 4),
            Text(file, style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant)),
            const SizedBox(height: 12),
            SelectableText(text, style: const TextStyle(fontSize: 12, height: 1.45)),
          ],
        ),
      ),
    );
  }

  Map<dynamic, dynamic> _info = const {};
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    final m = await EngineBridge.getAboutInfo();
    if (!mounted) return;
    setState(() {
      _info = m;
      _loading = false;
    });
  }

  Future<void> _openBugReportSheet() async {
    final logInfo = await EngineBridge.getDebugLogs();
    if (!mounted) return;
    final loggingOn = logInfo['enabled'] == true;
    final logBytes = (logInfo['sizeBytes'] as num?)?.toInt() ?? 0;
    // Empty unless publish config set one. An address compiled into the APK is extractable
    // from every copy handed out, so the sheet works fine without it: the share sheet still
    // reaches whatever mail or chat app you like.
    final devEmail = _info['devEmail']?.toString().trim() ?? '';
    final alwaysOnLogs = logInfo['alwaysOn'] == true;
    String? shotPath;
    final descCtrl = TextEditingController();
    String category = 'Video Render';
    bool includeLogs = alwaysOnLogs || loggingOn || logBytes > 0;
    bool sending = false;

    const categories = [
      'Video Render',
      'Face Quality',
      'Models Hub',
      'Settings / Crash',
      'Other',
    ];

    await showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      builder: (ctx) {
        return StatefulBuilder(
          builder: (ctx, setSheetState) {
            final cs = Theme.of(ctx).colorScheme;
            return Padding(
              padding: EdgeInsets.fromLTRB(
                18,
                18,
                18,
                MediaQuery.of(ctx).viewInsets.bottom + 20,
              ),
              child: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Icon(Icons.bug_report_rounded, color: cs.primary),
                        const SizedBox(width: 8),
                        const Expanded(
                          child: Text(
                            'Report a Bug to Developer',
                            style: TextStyle(
                              fontSize: 17,
                              fontWeight: FontWeight.w800,
                            ),
                          ),
                        ),
                        IconButton(
                          icon: const Icon(Icons.close_rounded),
                          onPressed: () => Navigator.pop(ctx),
                        ),
                      ],
                    ),
                    const SizedBox(height: 6),
                    Text(
                      devEmail.isEmpty
                          ? 'Sent through your share sheet — nothing leaves the phone on its own.'
                          : 'Target: $devEmail · No data is ever sent automatically.',
                      style: TextStyle(
                        fontSize: 11.8,
                        color: cs.onSurfaceVariant,
                      ),
                    ),
                    const SizedBox(height: 12),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      children: categories.map((cat) {
                        return ChoiceChip(
                          label: Text(cat),
                          selected: category == cat,
                          onSelected: (_) =>
                              setSheetState(() => category = cat),
                        );
                      }).toList(),
                    ),
                    const SizedBox(height: 12),
                    TextField(
                      controller: descCtrl,
                      maxLines: 4,
                      decoration: InputDecoration(
                        labelText:
                            'Describe what happened & steps to reproduce',
                        hintText:
                            'e.g. Video render froze at 40% on 1080p clip...',
                        border: OutlineInputBorder(
                          borderRadius: BorderRadius.circular(12),
                        ),
                      ),
                    ),
                    const SizedBox(height: 10),
                    CheckboxListTile(
                      contentPadding: EdgeInsets.zero,
                      value: includeLogs,
                      onChanged: (v) =>
                          setSheetState(() => includeLogs = v ?? false),
                      title: Text(
                        'Include Local Diagnostic Logs (${(logBytes / 1024).toStringAsFixed(1)} KB)',
                        style: const TextStyle(
                          fontSize: 13.5,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                      subtitle: Text(
                        'Always on, capped at 2 MB, timings and errors only. Never pixels, '
                        'file names or paths.',
                        style: TextStyle(
                          fontSize: 11.3,
                          color: cs.onSurfaceVariant,
                        ),
                      ),
                    ),
                    const SizedBox(height: 6),
                    // One tap, one frame, this app's own window. No permission prompt and no
                    // background capture.
                    Row(
                      children: [
                        OutlinedButton.icon(
                          onPressed: sending
                              ? null
                              : () async {
                                  final r = await EngineBridge.captureBugScreenshot();
                                  if (!ctx.mounted) return;
                                  if (r['ok'] == true) {
                                    setSheetState(() => shotPath = r['path']?.toString());
                                  } else {
                                    ScaffoldMessenger.of(ctx).showSnackBar(
                                      SnackBar(
                                        content: Text(
                                          r['error']?.toString() ??
                                              'Could not capture the screen',
                                        ),
                                      ),
                                    );
                                  }
                                },
                          icon: const Icon(Icons.photo_camera_rounded, size: 18),
                          label: Text(
                            shotPath == null ? 'Attach screenshot' : 'Screenshot attached',
                          ),
                        ),
                        if (shotPath != null)
                          IconButton(
                            tooltip: 'Remove screenshot',
                            icon: const Icon(Icons.close_rounded, size: 18),
                            onPressed: () => setSheetState(() => shotPath = null),
                          ),
                      ],
                    ),
                    const SizedBox(height: 12),
                    SizedBox(
                      width: double.infinity,
                      child: FilledButton.icon(
                        onPressed: sending
                            ? null
                            : () async {
                                setSheetState(() => sending = true);
                                final res = await EngineBridge.exportBugReport(
                                  category: category,
                                  description: descCtrl.text.trim(),
                                  includeLogs: includeLogs,
                                  email: devEmail,
                                  screenshotPath: shotPath,
                                );
                                if (ctx.mounted) Navigator.pop(ctx);
                                if (mounted && res['ok'] != true) {
                                  ScaffoldMessenger.of(context).showSnackBar(
                                    SnackBar(
                                      content: Text(
                                        res['error']?.toString() ??
                                            'Could not launch email app',
                                      ),
                                    ),
                                  );
                                }
                              },
                        icon: sending
                            ? const SizedBox(
                                width: 16,
                                height: 16,
                                child: CircularProgressIndicator(
                                  strokeWidth: 2,
                                ),
                              )
                            : const Icon(Icons.send_rounded, size: 18),
                        label: Text(
                          sending
                              ? 'Preparing Report...'
                              : 'Compose Bug Report',
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            );
          },
        );
      },
    );
    descCtrl.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final changelogRaw = (_info['changelog'] as List<dynamic>? ?? const [])
        .map((e) => ChangelogItem.fromMap(e as Map<dynamic, dynamic>))
        .toList();
    final currentRelease = changelogRaw.isNotEmpty ? changelogRaw.first : null;
    final previousReleases = changelogRaw.length > 1
        ? changelogRaw.sublist(1)
        : const <ChangelogItem>[];

    return Scaffold(
      appBar: AppBar(
        title: const Text('About & Release Notes'),
        actions: [
          IconButton(
            tooltip: 'Report Bug / Feedback',
            icon: const Icon(Icons.bug_report_outlined),
            onPressed: _openBugReportSheet,
          ),
        ],
      ),
      body: _loading
          ? const Center(child: CircularProgressIndicator())
          : ListView(
              physics: const BouncingScrollPhysics(),
              padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
              children: [
                // Brand banner. The artwork is 1672x941 (16:9-ish) and was drawn to be read
                // as a wide header, so it is given the full width at its own aspect ratio
                // rather than cropped into a square where the wordmark and tagline would
                // both be lost. No overlay text: the banner already carries the name, the
                // tagline and the platforms, and stacking our own type on top of it would be
                // the same duplication the old logo had.
                ClipRRect(
                  borderRadius: BorderRadius.circular(20),
                  child: AspectRatio(
                    aspectRatio: 1672 / 941,
                    child: Image.asset(
                      'assets/brand/banner.jpg',
                      fit: BoxFit.cover,
                      // Previous version decoded at 720 while laying out at full width on a
                      // 1080p phone — an upscale, which is why it looked soft. Decode at the
                      // asset's own width and let the device downscale if anything.
                      cacheWidth: 1080,
                      // Smooth downscale instead of the default low-quality filter. This is
                      // what makes a gradient-heavy banner stop looking striped.
                      filterQuality: FilterQuality.high,
                    ),
                  ),
                ),
                const SizedBox(height: 14),
                // Brand Hero + Exclusive Author Attribution
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(18),
                    child: Column(
                      children: [
                        Row(
                          children: [
                            ClipRRect(
                              borderRadius: BorderRadius.circular(18),
                              child: Image.asset(
                                // The cleaned brand mark: the old brand_logo.png had the
                                // wordmark baked into the artwork, which is unreadable at
                                // 64px and duplicated the app name beside it.
                                'assets/brand/icon_192.png',
                                width: 64,
                                height: 64,
                              ),
                            ),
                            const SizedBox(width: 14),
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  const Text(
                                    'TurboSwap',
                                    style: TextStyle(
                                      fontSize: 22,
                                      fontWeight: FontWeight.w800,
                                    ),
                                  ),
                                  const SizedBox(height: 2),
                                  Text(
                                    // This header used to read `1.1.0.27 · Build 100` while
                                    // the release card a screen below read `Build 107`. 100 was
                                    // versionCode, which had been frozen for a reason that did
                                    // not hold up; the two are the same number now, and this
                                    // reads the release build either way.
                                    // The revision letter is part of the build's identity, not
                                    // decoration: in a one-fix-per-build cycle every letter
                                    // shares one versionCode, so this line is the only thing
                                    // that tells two installations apart.
                                    'v${_info['versionName'] ?? '0.19.0'} · Build ${_info['releaseBuild'] ?? _info['versionCode'] ?? 35}${_info['revision'] ?? ''}',
                                    style: TextStyle(
                                      fontSize: 13.5,
                                      fontWeight: FontWeight.w700,
                                      color: cs.primary,
                                    ),
                                  ),
                                  const SizedBox(height: 4),
                                  Text(
                                    'On-Device Neural + GLES 3.0 Photo & Video Swap Studio',
                                    style: TextStyle(
                                      fontSize: 12,
                                      color: cs.onSurfaceVariant,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 14),
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.symmetric(
                            horizontal: 14,
                            vertical: 10,
                          ),
                          decoration: BoxDecoration(
                            color: cs.primary.withValues(alpha: 0.12),
                            borderRadius: BorderRadius.circular(12),
                            border: Border.all(
                              color: cs.primary.withValues(alpha: 0.3),
                            ),
                          ),
                          child: Row(
                            children: [
                              Icon(
                                Icons.person_pin_rounded,
                                color: cs.primary,
                                size: 20,
                              ),
                              const SizedBox(width: 10),
                              Expanded(child: Wrap(children: [
                                const Text('Author & Creator: ', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                                Text('chefnero2999', style: TextStyle(fontSize: 14, fontWeight: FontWeight.w800, color: cs.primary)),
                              ])),
                            ],
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 16),

                // GitHub-Release Style Current Release Card + Neat Expandable Previous Releases
                if (currentRelease != null) ...[
                  _buildCurrentReleaseCard(cs, currentRelease),
                  const SizedBox(height: 12),
                ],
                if (previousReleases.isNotEmpty) ...[
                  Card(
                    clipBehavior: Clip.antiAlias,
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Padding(
                          padding: const EdgeInsets.fromLTRB(16, 14, 16, 6),
                          child: Row(
                            children: [
                              Icon(
                                Icons.history_rounded,
                                size: 18,
                                color: cs.primary,
                              ),
                              const SizedBox(width: 8),
                              const Text(
                                'Previous Releases',
                                style: TextStyle(
                                  fontSize: 14.5,
                                  fontWeight: FontWeight.w800,
                                ),
                              ),
                            ],
                          ),
                        ),
                        for (int i = 0; i < previousReleases.length; i++) ...[
                          if (i > 0) const Divider(height: 1),
                          _buildExpandableRelease(cs, previousReleases[i]),
                        ],
                      ],
                    ),
                  ),
                  const SizedBox(height: 16),
                ],

                // Hardware Diagnostics
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Icon(
                              Icons.memory_rounded,
                              color: cs.primary,
                              size: 19,
                            ),
                            const SizedBox(width: 8),
                            const Expanded(child: Text(
                              'Device & Engine Diagnostics',
                              style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800),
                            )),
                          ],
                        ),
                        const SizedBox(height: 10),
                        _kv(
                          cs,
                          'SoC / Tier',
                          '${_info['chipset'] ?? 'Unknown'} (${_info['socLabel'] ?? ''})',
                        ),
                        _kv(
                          cs,
                          'GPU Renderer',
                          '${_info['gpuProfile'] ?? 'Unknown'}',
                        ),
                        _kv(
                          cs,
                          'Neural Backend',
                          '${_info['executionMode'] ?? 'ARM64 NEON'}',
                        ),
                        _kv(
                          cs,
                          'RAM',
                          '${((_info['ramGb'] as num?) ?? 0).toStringAsFixed(2)} GB (${_info['ramMb'] ?? 0} MB)',
                        ),
                        _kv(cs, 'Android API', 'API ${_info['apiLevel'] ?? 0}'),
                        _kv(
                          cs,
                          'Network Policy',
                          'Zero background traffic · Offline on-device',
                        ),
                        if ((_info['securitySummary']?.toString() ?? '')
                            .isNotEmpty)
                          _kv(
                            cs,
                            'Runtime Guard',
                            _info['securitySummary'].toString(),
                          ),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 16),

                // Legal Disclaimer & Acceptable Use
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Icon(
                              Icons.gavel_rounded,
                              color: cs.tertiary,
                              size: 19,
                            ),
                            const SizedBox(width: 8),
                            const Expanded(child: Text(
                              'Legal Disclaimer & Acceptable Use',
                              style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800),
                            )),
                          ],
                        ),
                        const SizedBox(height: 10),
                        Text(
                          'Use this only with people who agreed to it.\n\n'
                          'Everything runs on your device. Nothing is uploaded.\n\n'
                          'No nude or sexual images of real people. No impersonation, fraud '
                          'or harassment. You are responsible for following the law where you '
                          'live.\n\n'
                          'Provided as is, with no warranty. The developer is not liable for '
                          'what you make with it.',
                          style: TextStyle(
                            fontSize: 12.2,
                            height: 1.48,
                            color: cs.onSurfaceVariant,
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 16),

                // Synthetic media disclosure.
                //
                // Not a legal opinion and not decoration: EU AI Act Article 50 requires that
                // AI-generated or manipulated content be disclosed, and it names deepfake
                // generation explicitly. Store policy for synthetic media asks the same thing.
                // Saying it in About is the minimum; a marker on exported files would be the
                // next step and is not in this build.
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Icon(Icons.info_outline_rounded, color: cs.error, size: 19),
                            const SizedBox(width: 8),
                            const Expanded(
                              child: Text(
                                'Synthetic media',
                                style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800),
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 8),
                        const Text(
                          'Results are AI-generated, not real photos. Say so when you '
                          'share them.',
                          style: TextStyle(fontSize: 12),
                        ),
                        const SizedBox(height: 6),
                        const Text(
                          'Use only faces you have permission to use. Replacing a real '
                          "person's face without their consent can be unlawful regardless of "
                          'how the file was made, and app stores remove apps for it.',
                          style: TextStyle(fontSize: 12),
                        ),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 12),
                // Open-Source, Models & Third-Party Credits
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Icon(
                              Icons.handshake_rounded,
                              color: cs.secondary,
                              size: 19,
                            ),
                            const SizedBox(width: 8),
                            const Expanded(child: Text(
                              'Models & Open-Source Credits',
                              style: TextStyle(
                                fontSize: 15,
                                fontWeight: FontWeight.w800,
                              ),
                            )),
                          ],
                        ),
                        const SizedBox(height: 10),
                        const Text(
                          'Credits list what this is built on. They do not prove rights, and some model '
                          'licences are unresolved.',
                          style: TextStyle(fontSize: 12),
                        ),
                        const SizedBox(height: 10),
                        _creditRow(cs, 'Flutter and Dart', 'Google LLC and contributors · BSD-3-Clause'),
                        _creditRow(cs, 'ONNX Runtime', 'Microsoft Corporation and contributors · MIT'),
                        _creditRow(cs, 'Google ML Kit', 'Google LLC · ML Kit SDK terms, not an open-source licence'),
                        _creditRow(cs, 'AndroidX', 'The Android Open Source Project · Apache-2.0'),
                        _creditRow(cs, 'Material Design & Icons', 'Google LLC · Apache-2.0'),
                        _creditRow(cs, 'kotlinx.coroutines', 'JetBrains s.r.o. and contributors · Apache-2.0'),
                        for (final model in modelCredits)
                          _creditRow(cs, model.file,
                            '${model.credit}\n${model.status}\n${model.source}'),
                        const SizedBox(height: 8),
                        Text(
                          'Tap any file to read it.',
                          style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
                        ),
                        for (final f in _legalFiles)
                          ListTile(
                            dense: true,
                            contentPadding: EdgeInsets.zero,
                            visualDensity: VisualDensity.compact,
                            leading: Icon(Icons.description_outlined, size: 18, color: cs.primary),
                            title: Text(f.$2, style: const TextStyle(fontSize: 12.5)),
                            // The filename stays on screen: a notice you cannot name is
                            // a notice you cannot cite.
                            subtitle: Text(f.$1,
                                style: TextStyle(fontSize: 10.5, color: cs.onSurfaceVariant)),
                            trailing: const Icon(Icons.chevron_right_rounded, size: 18),
                            onTap: () => _openLegal(cs, f.$1),
                          ),
                      ],
                    ),
                  ),
                ),
              ],
            ),
    );
  }

  Widget _buildCurrentReleaseCard(ColorScheme cs, ChangelogItem c) {
    final lines = c.notes
        .split('\n')
        .map((l) => l.trim())
        .where((l) => l.isNotEmpty)
        .toList();

    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 10,
                    vertical: 4,
                  ),
                  decoration: BoxDecoration(
                    color: cs.primary.withValues(alpha: 0.16),
                    borderRadius: BorderRadius.circular(999),
                    border: Border.all(
                      color: cs.primary.withValues(alpha: 0.4),
                    ),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(
                        Icons.new_releases_rounded,
                        size: 14,
                        color: cs.primary,
                      ),
                      const SizedBox(width: 5),
                      Text(
                        'v${c.version} · Build ${c.build}',
                        style: TextStyle(
                          fontSize: 12,
                          fontWeight: FontWeight.w800,
                          color: cs.primary,
                        ),
                      ),
                    ],
                  ),
                ),
                const Spacer(),
                Text(
                  c.date,
                  style: TextStyle(
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    color: cs.onSurfaceVariant,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 10),
            Text(
              c.title,
              style: const TextStyle(
                fontSize: 17,
                fontWeight: FontWeight.w800,
                height: 1.25,
              ),
            ),
            const Divider(height: 22),
            for (final line in lines) _renderReleaseLine(cs, line),
          ],
        ),
      ),
    );
  }

  Widget _buildExpandableRelease(ColorScheme cs, ChangelogItem c) {
    final lines = c.notes
        .split('\n')
        .map((l) => l.trim())
        .where((l) => l.isNotEmpty)
        .toList();
    return ExpansionTile(
      tilePadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 2),
      childrenPadding: const EdgeInsets.fromLTRB(16, 0, 16, 12),
      title: Row(
        children: [
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
            decoration: BoxDecoration(
              color: cs.primary.withValues(alpha: 0.14),
              borderRadius: BorderRadius.circular(999),
            ),
            child: Text(
              'v${c.version} · #${c.build}',
              style: TextStyle(
                fontSize: 11,
                fontWeight: FontWeight.w800,
                color: cs.primary,
              ),
            ),
          ),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              c.title,
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
      subtitle: Text(
        c.date,
        style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
      ),
      children: [for (final line in lines) _renderReleaseLine(cs, line)],
    );
  }

  Widget _renderReleaseLine(ColorScheme cs, String line) {
    if (line.startsWith('### ')) {
      return Padding(
        padding: const EdgeInsets.only(top: 4, bottom: 8),
        child: Text(
          line.substring(4),
          style: TextStyle(
            fontSize: 14,
            fontWeight: FontWeight.w800,
            color: cs.primary,
          ),
        ),
      );
    }
    final clean = line.startsWith('- ') ? line.substring(2) : line;
    // Inline emphasis is parsed anywhere in the line, not just at the start.
    // The old version only matched `**bold**` as the opening token and then dumped the rest
    // of the line verbatim, so a sentence like "reported as **likely a CPU fallback**,
    // because..." rendered its asterisks to the user.
    return Padding(
      padding: const EdgeInsets.only(bottom: 9),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Padding(
            padding: const EdgeInsets.only(top: 6),
            child: Container(
              width: 6,
              height: 6,
              decoration: BoxDecoration(
                color: cs.primary,
                shape: BoxShape.circle,
              ),
            ),
          ),
          const SizedBox(width: 10),
          Expanded(
            child: RichText(
              text: TextSpan(
                style: TextStyle(
                  fontSize: 12.8,
                  height: 1.45,
                  color: cs.onSurfaceVariant,
                ),
                children: _inlineSpans(clean, cs),
              ),
            ),
          ),
        ],
      ),
    );
  }

  /// Splits a line into plain and emphasised runs.
  ///
  /// Handles `**bold**` and `*italic*`. Anything that is not a closed marker is left as
  /// literal text rather than swallowed, so a stray asterisk shows up as an asterisk instead
  /// of silently deleting the rest of the sentence.
  static List<TextSpan> _inlineSpans(String text, ColorScheme cs) {
    final spans = <TextSpan>[];
    final pattern = RegExp(r'\*\*(.+?)\*\*|\*(.+?)\*');
    var cursor = 0;
    for (final m in pattern.allMatches(text)) {
      if (m.start > cursor) {
        spans.add(TextSpan(text: text.substring(cursor, m.start)));
      }
      final bold = m.group(1);
      if (bold != null) {
        spans.add(TextSpan(
          text: bold,
          style: TextStyle(
            fontWeight: FontWeight.w800,
            color: cs.onSurface,
          ),
        ));
      } else {
        spans.add(TextSpan(
          text: m.group(2) ?? '',
          style: const TextStyle(fontStyle: FontStyle.italic),
        ));
      }
      cursor = m.end;
    }
    if (cursor < text.length) {
      spans.add(TextSpan(text: text.substring(cursor)));
    }
    // A line that was entirely consumed by an unclosed marker would otherwise render as an
    // empty bullet, so fall back to the raw text.
    if (spans.isEmpty) spans.add(TextSpan(text: text));
    return spans;
  }

  Widget _kv(ColorScheme cs, String k, String v) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 5),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 112,
            child: Text(
              k,
              style: TextStyle(fontSize: 12.2, color: cs.onSurfaceVariant),
            ),
          ),
          Expanded(
            child: Text(
              v,
              style: const TextStyle(
                fontSize: 12.2,
                fontWeight: FontWeight.w600,
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _creditRow(ColorScheme cs, String title, String subtitle) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            title,
            style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 1),
          Text(
            subtitle,
            style: TextStyle(fontSize: 11.8, color: cs.onSurfaceVariant),
          ),
        ],
      ),
    );
  }
}
