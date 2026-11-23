import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';

class AboutScreen extends StatefulWidget {
  const AboutScreen({super.key});

  @override
  State<AboutScreen> createState() => _AboutScreenState();
}

class _AboutScreenState extends State<AboutScreen> {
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
    final devEmail = _info['devEmail']?.toString() ?? 'turboswap.dev@gmail.com';
    final descCtrl = TextEditingController();
    String category = 'Video Render';
    bool includeLogs = loggingOn || logBytes > 0;
    bool sending = false;

    const categories = ['Video Render', 'Face Quality', 'Models Hub', 'Settings / Crash', 'Other'];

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
                            style: TextStyle(fontSize: 17, fontWeight: FontWeight.w800),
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
                      'Target: $devEmail · No data is ever sent automatically.',
                      style: TextStyle(fontSize: 11.8, color: cs.onSurfaceVariant),
                    ),
                    const SizedBox(height: 12),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      children: categories.map((cat) {
                        return ChoiceChip(
                          label: Text(cat),
                          selected: category == cat,
                          onSelected: (_) => setSheetState(() => category = cat),
                        );
                      }).toList(),
                    ),
                    const SizedBox(height: 12),
                    TextField(
                      controller: descCtrl,
                      maxLines: 4,
                      decoration: InputDecoration(
                        labelText: 'Describe what happened & steps to reproduce',
                        hintText: 'e.g. Video render froze at 40% on 1080p clip...',
                        border: OutlineInputBorder(borderRadius: BorderRadius.circular(12)),
                      ),
                    ),
                    const SizedBox(height: 10),
                    CheckboxListTile(
                      contentPadding: EdgeInsets.zero,
                      value: includeLogs,
                      onChanged: (v) => setSheetState(() => includeLogs = v ?? false),
                      title: Text(
                        'Include Local Diagnostic Logs (${(logBytes / 1024).toStringAsFixed(1)} KB)',
                        style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w600),
                      ),
                      subtitle: Text(
                        loggingOn
                            ? 'Logging is ON. Only engine timings, device SoC, & errors are included.'
                            : 'Logging is currently OFF. Enable "Diagnostic Debug Logs" in Settings before reproducing an issue to capture logs.',
                        style: TextStyle(
                          fontSize: 11.3,
                          color: loggingOn ? cs.onSurfaceVariant : cs.tertiary,
                        ),
                      ),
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
                                );
                                if (ctx.mounted) Navigator.pop(ctx);
                                if (mounted && res['ok'] != true) {
                                  ScaffoldMessenger.of(context).showSnackBar(
                                    SnackBar(
                                      content: Text(
                                        res['error']?.toString() ?? 'Could not launch email app',
                                      ),
                                    ),
                                  );
                                }
                              },
                        icon: sending
                            ? const SizedBox(
                                width: 16,
                                height: 16,
                                child: CircularProgressIndicator(strokeWidth: 2),
                              )
                            : const Icon(Icons.send_rounded, size: 18),
                        label: Text(sending ? 'Preparing Report...' : 'Compose Bug Report'),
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
    final previousReleases = changelogRaw.length > 1 ? changelogRaw.sublist(1) : const <ChangelogItem>[];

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
                              child: Image.asset('assets/brand_logo.png', width: 64, height: 64),
                            ),
                            const SizedBox(width: 14),
                            Expanded(
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  const Text(
                                    'TurboSwap',
                                    style: TextStyle(fontSize: 22, fontWeight: FontWeight.w800),
                                  ),
                                  const SizedBox(height: 2),
                                  Text(
                                    'v${_info['versionName'] ?? '0.15.0'} · Build ${_info['versionCode'] ?? 19}',
                                    style: TextStyle(
                                      fontSize: 13.5,
                                      fontWeight: FontWeight.w700,
                                      color: cs.primary,
                                    ),
                                  ),
                                  const SizedBox(height: 4),
                                  Text(
                                    'On-Device Neural + GLES 3.0 Photo & Video Swap Studio',
                                    style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
                                  ),
                                ],
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 14),
                        Container(
                          width: double.infinity,
                          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                          decoration: BoxDecoration(
                            color: cs.primary.withValues(alpha: 0.12),
                            borderRadius: BorderRadius.circular(12),
                            border: Border.all(color: cs.primary.withValues(alpha: 0.3)),
                          ),
                          child: Row(
                            children: [
                              Icon(Icons.person_pin_rounded, color: cs.primary, size: 20),
                              const SizedBox(width: 10),
                              const Text(
                                'Author & Creator: ',
                                style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600),
                              ),
                              Text(
                                'chefnero2999',
                                style: TextStyle(
                                  fontSize: 14,
                                  fontWeight: FontWeight.w800,
                                  color: cs.primary,
                                ),
                              ),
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
                              Icon(Icons.history_rounded, size: 18, color: cs.primary),
                              const SizedBox(width: 8),
                              const Text('Previous Releases', style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.w800)),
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
                            Icon(Icons.memory_rounded, color: cs.primary, size: 19),
                            const SizedBox(width: 8),
                            const Text('Device & Engine Diagnostics', style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800)),
                          ],
                        ),
                        const SizedBox(height: 10),
                        _kv(cs, 'SoC / Tier', '${_info['chipset'] ?? 'Unknown'} (${_info['socLabel'] ?? ''})'),
                        _kv(cs, 'GPU Renderer', '${_info['gpuProfile'] ?? 'Unknown'}'),
                        _kv(cs, 'Neural Backend', '${_info['executionMode'] ?? 'ARM64 NEON'}'),
                        _kv(cs, 'RAM', '${((_info['ramGb'] as num?) ?? 0).toStringAsFixed(2)} GB (${_info['ramMb'] ?? 0} MB)'),
                        _kv(cs, 'Android API', 'API ${_info['apiLevel'] ?? 0}'),
                        _kv(cs, 'Network Policy', 'Zero background traffic · Offline on-device'),
                      ],
                    ),
                  ),
                ),
                const SizedBox(height: 16),

                // Open-Source, Models & Third-Party Credits
                Card(
                  child: Padding(
                    padding: const EdgeInsets.all(16),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Icon(Icons.handshake_rounded, color: cs.secondary, size: 19),
                            const SizedBox(width: 8),
                            const Text('Models & Open-Source Credits', style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800)),
                          ],
                        ),
                        const SizedBox(height: 10),
                        _creditRow(cs, 'Microsoft ONNX Runtime', 'MIT License · Mobile XNNPACK / NEON inference runtime'),
                        _creditRow(cs, 'InsightFace (ArcFace R50)', 'InsightFace Non-Commercial · 512-d facial identity embedder'),
                        _creditRow(cs, 'GuijiAI (HiFiFace-256)', 'GuijiAI Research · Neural face synthesis & learned mask'),
                        _creditRow(cs, 'FaceFusion (CrossFace, HyperSwap, SimSwap)', 'FaceFusion Project · CrossFace converters & model ecosystem'),
                        _creditRow(cs, 'DeepFaceLab (XSeg-1) & yakhyo (BiSeNet)', 'GPL-3.0 / MIT · Semantic occlusion & face parsing'),
                        _creditRow(cs, 'GPEN, TencentARC (GFPGAN v1.4) & SPAN', 'GPEN Non-Commercial / Apache-2.0 · Face restoration & 4× upscaling'),
                        _creditRow(cs, 'Google ML Kit & Flutter / Material UI', 'Apache-2.0 / BSD-3 · On-device landmarks & adaptive Material 3 UI'),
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
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                  decoration: BoxDecoration(
                    color: cs.primary.withValues(alpha: 0.16),
                    borderRadius: BorderRadius.circular(999),
                    border: Border.all(color: cs.primary.withValues(alpha: 0.4)),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(Icons.new_releases_rounded, size: 14, color: cs.primary),
                      const SizedBox(width: 5),
                      Text(
                        'v${c.version} · Build ${c.build}',
                        style: TextStyle(fontSize: 12, fontWeight: FontWeight.w800, color: cs.primary),
                      ),
                    ],
                  ),
                ),
                const Spacer(),
                Text(
                  c.date,
                  style: TextStyle(fontSize: 12, fontWeight: FontWeight.w600, color: cs.onSurfaceVariant),
                ),
              ],
            ),
            const SizedBox(height: 10),
            Text(
              c.title,
              style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w800, height: 1.25),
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
              style: TextStyle(fontSize: 11, fontWeight: FontWeight.w800, color: cs.primary),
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
      subtitle: Text(c.date, style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant)),
      children: [
        for (final line in lines) _renderReleaseLine(cs, line),
      ],
    );
  }

  Widget _renderReleaseLine(ColorScheme cs, String line) {
    if (line.startsWith('### ')) {
      return Padding(
        padding: const EdgeInsets.only(top: 4, bottom: 8),
        child: Text(
          line.substring(4),
          style: TextStyle(fontSize: 14, fontWeight: FontWeight.w800, color: cs.primary),
        ),
      );
    }
    final clean = line.startsWith('- ') ? line.substring(2) : line;
    final boldMatch = RegExp(r'^\*\*(.+?)\*\*\s*(.*)$').firstMatch(clean);
    if (boldMatch != null) {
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
                decoration: BoxDecoration(color: cs.primary, shape: BoxShape.circle),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: RichText(
                text: TextSpan(
                  style: TextStyle(fontSize: 12.8, height: 1.45, color: cs.onSurface),
                  children: [
                    TextSpan(
                      text: '${boldMatch.group(1)} ',
                      style: const TextStyle(fontWeight: FontWeight.w800),
                    ),
                    TextSpan(
                      text: boldMatch.group(2) ?? '',
                      style: TextStyle(color: cs.onSurfaceVariant),
                    ),
                  ],
                ),
              ),
            ),
          ],
        ),
      );
    }
    return Padding(
      padding: const EdgeInsets.only(bottom: 7),
      child: Text(clean, style: TextStyle(fontSize: 12.8, height: 1.45, color: cs.onSurfaceVariant)),
    );
  }

  Widget _kv(ColorScheme cs, String k, String v) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 5),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          SizedBox(
            width: 112,
            child: Text(k, style: TextStyle(fontSize: 12.2, color: cs.onSurfaceVariant)),
          ),
          Expanded(
            child: Text(v, style: const TextStyle(fontSize: 12.2, fontWeight: FontWeight.w600)),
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
          Text(title, style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w700)),
          const SizedBox(height: 1),
          Text(subtitle, style: TextStyle(fontSize: 11.8, color: cs.onSurfaceVariant)),
        ],
      ),
    );
  }
}
