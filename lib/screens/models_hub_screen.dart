import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';

class ModelsHubScreen extends StatefulWidget {
  final ModelsSnapshot snapshot;
  final AppSettingsModel settings;
  final VoidCallback onRefresh;
  final Future<void> Function(Map<String, dynamic> patch) onUpdateSettings;

  const ModelsHubScreen({
    super.key,
    required this.snapshot,
    required this.settings,
    required this.onRefresh,
    required this.onUpdateSettings,
  });

  @override
  State<ModelsHubScreen> createState() => _ModelsHubScreenState();
}

class _ModelsHubScreenState extends State<ModelsHubScreen> {
  final TextEditingController _mirrorCtrl = TextEditingController();
  bool _mirrorLoaded = false;
  String _selectedCategory = 'all';
  bool _benchmarking = false;
  Map<dynamic, dynamic>? _lastBench;

  static const _categories = [
    ('all', 'All'),
    ('embedder', 'Identity'),
    ('swapper', 'Swappers'),
    ('masker', 'Masks'),
    ('restorer', 'Restorers'),
    ('upscaler', 'Upscaler'),
  ];

  @override
  void didUpdateWidget(covariant ModelsHubScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (!_mirrorLoaded && widget.snapshot.mirrorUrl.isNotEmpty) {
      _mirrorCtrl.text = widget.snapshot.mirrorUrl;
      _mirrorLoaded = true;
    }
  }

  @override
  void dispose() {
    _mirrorCtrl.dispose();
    super.dispose();
  }

  String _fmtSize(int bytes) {
    if (bytes >= 1024 * 1024 * 1024) {
      return '${(bytes / (1024 * 1024 * 1024)).toStringAsFixed(2)} GB';
    }
    return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
  }

  String _fmtSpeed(int bps) {
    if (bps <= 0) return '';
    final mbps = bps / (1024 * 1024);
    if (mbps >= 1.0) return '${mbps.toStringAsFixed(1)} MB/s';
    return '${(bps / 1024).toStringAsFixed(0)} KB/s';
  }

  bool _isActiveInSettings(ModelCatalogEntry m) {
    if (m.id == 'arcface') return m.installed;
    if (m.category == 'swapper') {
      if (widget.settings.activeSwapper == 'auto') return m.id == 'hififace' && m.installed;
      return widget.settings.activeSwapper == m.id && m.installed;
    }
    if (m.category == 'masker') {
      return widget.settings.activeMasker == m.id && m.installed;
    }
    if (m.category == 'restorer') {
      return widget.settings.activeRestorer == m.id && m.installed;
    }
    return false;
  }

  Future<void> _downloadBundle(String packId, String label) async {
    final res = await EngineBridge.downloadModelBundle(packId);
    if (!mounted) return;
    final ok = res['ok'] == true;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          ok
              ? 'Queued $label download (${(res['queued'] as List?)?.length ?? 0} models)'
              : (res['error']?.toString() ?? 'Could not queue pack'),
        ),
      ),
    );
  }

  Future<void> _runBenchmark() async {
    setState(() => _benchmarking = true);
    final res = await EngineBridge.runModelBenchmark();
    if (!mounted) return;
    setState(() {
      _benchmarking = false;
      _lastBench = res;
    });
  }

  Future<void> _verifySha(ModelCatalogEntry m) async {
    final res = await EngineBridge.verifyModelIntegrity(m.id);
    if (!mounted) return;
    final ok = res['ok'] == true;
    final sha = res['sha256']?.toString() ?? '';
    final shortSha = sha.length >= 16 ? '${sha.substring(0, 16)}…' : sha;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          ok
              ? '${m.title} verified · SHA-256 $shortSha (${_fmtSize((res['bytes'] as num?)?.toInt() ?? 0)})'
              : (res['error']?.toString() ?? 'Verification failed'),
        ),
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final snap = widget.snapshot;
    final filtered = _selectedCategory == 'all'
        ? snap.models
        : snap.models.where((m) => m.category == _selectedCategory).toList();
    final missingCore = snap.models.where((m) => m.role == 'required' && !m.installed).toList();

    return Scaffold(
      appBar: AppBar(
        title: const Text('Models Hub'),
        actions: [
          if (missingCore.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(right: 8),
              child: FilledButton.tonalIcon(
                onPressed: () => EngineBridge.startDownload(missingCore.map((m) => m.id).toList()),
                icon: const Icon(Icons.download_rounded, size: 17),
                label: const Text('Core Stack'),
              ),
            ),
          IconButton(
            tooltip: 'Refresh Status',
            onPressed: widget.onRefresh,
            icon: const Icon(Icons.refresh_rounded),
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
        children: [
          // Storage Summary + Benchmark Card
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Container(
                        width: 44,
                        height: 44,
                        decoration: BoxDecoration(
                          color: (snap.coreReady ? const Color(0xFF10B981) : cs.primary).withValues(alpha: 0.16),
                          borderRadius: BorderRadius.circular(14),
                        ),
                        child: Icon(
                          snap.coreReady ? Icons.verified_rounded : Icons.hub_rounded,
                          color: snap.coreReady ? const Color(0xFF10B981) : cs.primary,
                        ),
                      ),
                      const SizedBox(width: 14),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              snap.coreReady ? 'Neural Engine Ready' : 'Core Models Required',
                              style: const TextStyle(fontSize: 15.5, fontWeight: FontWeight.w800),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              snap.coreReady
                                  ? 'Installed: ${snap.models.where((m) => m.installed).length}/${snap.models.length} models · ${_fmtSize(snap.totalInstalledBytes)}'
                                  : 'Missing core: ${snap.missingCore.isNotEmpty ? snap.missingCore.join(", ") : "ArcFace + Core Swapper"}',
                              style: TextStyle(fontSize: 12.2, color: cs.onSurfaceVariant),
                            ),
                          ],
                        ),
                      ),
                      OutlinedButton.icon(
                        onPressed: () async {
                          final res = await EngineBridge.importOnnxFile();
                          if (res['ok'] == true) {
                            widget.onRefresh();
                          } else if (context.mounted && res['cancelled'] != true) {
                            ScaffoldMessenger.of(context).showSnackBar(
                              SnackBar(content: Text(res['error']?.toString() ?? 'Import failed')),
                            );
                          }
                        },
                        icon: const Icon(Icons.upload_file_rounded, size: 17),
                        label: const Text('Import'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),
                  Row(
                    children: [
                      Expanded(
                        child: FilledButton.tonalIcon(
                          onPressed: _benchmarking ? null : _runBenchmark,
                          icon: _benchmarking
                              ? const SizedBox(width: 15, height: 15, child: CircularProgressIndicator(strokeWidth: 2))
                              : const Icon(Icons.speed_rounded, size: 17),
                          label: Text(_benchmarking ? 'Benchmarking...' : 'Benchmark Neural Speed'),
                        ),
                      ),
                      const SizedBox(width: 10),
                      FilterChip(
                        label: const Text('Wi-Fi Only'),
                        avatar: const Icon(Icons.wifi_rounded, size: 16),
                        selected: widget.settings.wifiOnlyDownloads,
                        onSelected: (v) => widget.onUpdateSettings({'wifiOnlyDownloads': v}),
                      ),
                    ],
                  ),
                  if (_lastBench != null) ...[
                    const SizedBox(height: 10),
                    Container(
                      width: double.infinity,
                      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
                      decoration: BoxDecoration(
                        color: cs.surfaceContainerHigh,
                        borderRadius: BorderRadius.circular(10),
                      ),
                      child: Builder(
                        builder: (_) {
                          final ok = _lastBench!['ready'] == true || _lastBench!['ok'] == true;
                          if (ok) {
                            final arc = (_lastBench!['arcFaceMs'] as num?)?.toDouble() ?? 0.0;
                            final swap = (_lastBench!['swapMs'] as num?)?.toDouble() ?? 0.0;
                            final mask = (_lastBench!['maskMs'] as num?)?.toDouble() ?? 0.0;
                            final est10 = (_lastBench!['est10sSec'] as num?)?.toDouble() ?? 0.0;
                            final id = _lastBench!['swapperId']?.toString() ?? 'swapper';
                            final mode = _lastBench!['executionMode']?.toString() ?? '';
                            return Text(
                              'Ready ($id) · ArcFace ${arc.toStringAsFixed(0)}ms · Swap ${swap.toStringAsFixed(0)}ms'
                              '${mask > 0 ? " · Mask ${mask.toStringAsFixed(0)}ms" : ""}'
                              '${est10 > 0 ? " · Est. 10s clip: ~${est10.toStringAsFixed(1)}s" : ""}\n$mode',
                              style: TextStyle(fontSize: 11.8, fontWeight: FontWeight.w600, color: cs.primary),
                            );
                          }
                          final missing = (_lastBench!['missingCore'] as List<dynamic>? ?? const [])
                              .map((e) => e.toString())
                              .toList();
                          final msg = missing.isNotEmpty
                              ? 'Missing required core model(s):\n• ${missing.join("\n• ")}'
                              : (_lastBench!['error']?.toString() ?? 'Install ArcFace + a core swapper stack first');
                          return Text(
                            msg,
                            style: TextStyle(fontSize: 11.8, fontWeight: FontWeight.w600, color: cs.error),
                          );
                        },
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),

          // One-Tap Model Bundle Packs
          Card(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(Icons.inventory_2_rounded, size: 17, color: cs.primary),
                      const SizedBox(width: 7),
                      const Text('One-Tap Model Bundles', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: [
                      FilledButton.tonalIcon(
                        onPressed: () => _downloadBundle('starter', 'Starter Pack'),
                        icon: const Icon(Icons.flash_on_rounded, size: 16),
                        label: const Text('Starter Pack'),
                      ),
                      FilledButton.tonalIcon(
                        onPressed: () => _downloadBundle('ultra', 'Ultra Quality Pack'),
                        icon: const Icon(Icons.auto_awesome_rounded, size: 16),
                        label: const Text('Ultra Quality'),
                      ),
                      FilledButton.tonalIcon(
                        onPressed: () => _downloadBundle('video_fast', 'Video Speed Pack'),
                        icon: const Icon(Icons.movie_filter_rounded, size: 16),
                        label: const Text('Video Speed'),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),

          // Category Filter Chips
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: Row(
              children: _categories.map((cat) {
                final selected = _selectedCategory == cat.$1;
                return Padding(
                  padding: const EdgeInsets.only(right: 8),
                  child: ChoiceChip(
                    label: Text(cat.$2),
                    selected: selected,
                    onSelected: (_) => setState(() => _selectedCategory = cat.$1),
                  ),
                );
              }).toList(),
            ),
          ),
          const SizedBox(height: 12),

          // Custom Mirror URL Card
          Card(
            child: ExpansionTile(
              shape: const Border(),
              collapsedShape: const Border(),
              leading: Icon(Icons.dns_rounded, color: cs.primary, size: 20),
              title: const Text('Custom Mirror / Quantized Release URL', style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w700)),
              subtitle: Text(
                _mirrorCtrl.text.isEmpty ? 'Default: Hugging Face (facefusion)' : _mirrorCtrl.text,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant),
              ),
              children: [
                Padding(
                  padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
                  child: Column(
                    children: [
                      TextField(
                        controller: _mirrorCtrl,
                        decoration: const InputDecoration(
                          hintText: 'https://github.com/.../releases/download/models',
                          isDense: true,
                          border: OutlineInputBorder(),
                        ),
                      ),
                      const SizedBox(height: 10),
                      Row(
                        children: [
                          FilledButton.tonal(
                            onPressed: () async {
                              await EngineBridge.setMirrorUrl(_mirrorCtrl.text.trim());
                              widget.onRefresh();
                              if (context.mounted) {
                                ScaffoldMessenger.of(context).showSnackBar(
                                  const SnackBar(content: Text('Mirror URL saved')),
                                );
                              }
                            },
                            child: const Text('Save Mirror'),
                          ),
                          const SizedBox(width: 10),
                          TextButton(
                            onPressed: () async {
                              _mirrorCtrl.clear();
                              await EngineBridge.setMirrorUrl('');
                              widget.onRefresh();
                            },
                            child: const Text('Reset to Hugging Face'),
                          ),
                        ],
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
          const SizedBox(height: 12),

          // Model Cards
          for (final m in filtered) ...[
            _buildModelCard(context, cs, m),
            const SizedBox(height: 10),
          ],
        ],
      ),
    );
  }

  Widget _buildModelCard(BuildContext context, ColorScheme cs, ModelCatalogEntry m) {
    final badgeColor = switch (m.role) {
      'required' => cs.primary,
      'recommended' => cs.secondary,
      _ => cs.onSurfaceVariant,
    };
    final active = _isActiveInSettings(m);

    return Card(
      child: Padding(
        padding: const EdgeInsets.all(15),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(
                    m.title,
                    style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w800),
                  ),
                ),
                if (active)
                  Container(
                    margin: const EdgeInsets.only(right: 6),
                    padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                    decoration: BoxDecoration(
                      color: const Color(0xFF10B981).withValues(alpha: 0.16),
                      borderRadius: BorderRadius.circular(999),
                    ),
                    child: const Text(
                      'ACTIVE',
                      style: TextStyle(fontSize: 10, fontWeight: FontWeight.w800, color: Color(0xFF10B981)),
                    ),
                  ),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                  decoration: BoxDecoration(
                    color: badgeColor.withValues(alpha: 0.14),
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text(
                    m.role.toUpperCase(),
                    style: TextStyle(fontSize: 10, fontWeight: FontWeight.w800, color: badgeColor),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 4),
            Text(m.subtitle, style: TextStyle(fontSize: 12.5, color: cs.onSurfaceVariant)),
            const SizedBox(height: 6),
            Text(
              '${m.installed ? m.installedFile : m.primaryFile} · ${_fmtSize(m.installed ? m.installedBytes : m.expectedBytes)} · ${m.license}',
              style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant.withValues(alpha: 0.85)),
            ),
            if (m.downloading) ...[
              const SizedBox(height: 10),
              ClipRRect(
                borderRadius: BorderRadius.circular(999),
                child: LinearProgressIndicator(value: m.progress, minHeight: 6),
              ),
              const SizedBox(height: 5),
              Text(
                '${(m.progress * 100).toStringAsFixed(0)}% · ${_fmtSize(m.downloadedBytes)} / ${_fmtSize(m.totalBytes)} ${_fmtSpeed(m.speedBps)}',
                style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w600, color: cs.primary),
              ),
            ],
            if (m.error.isNotEmpty) ...[
              const SizedBox(height: 6),
              Text(m.error, style: TextStyle(fontSize: 11.5, color: cs.error)),
            ],
            const SizedBox(height: 10),
            Row(
              children: [
                if (m.downloading)
                  OutlinedButton.icon(
                    onPressed: () => EngineBridge.cancelDownload(m.id),
                    icon: const Icon(Icons.close_rounded, size: 17),
                    label: const Text('Cancel'),
                  )
                else if (m.installed) ...[
                  const Icon(Icons.check_circle_rounded, color: Color(0xFF10B981), size: 18),
                  const SizedBox(width: 6),
                  const Text('Installed', style: TextStyle(fontWeight: FontWeight.w700, color: Color(0xFF10B981))),
                  const Spacer(),
                  TextButton.icon(
                    onPressed: () => _verifySha(m),
                    icon: const Icon(Icons.verified_user_outlined, size: 17),
                    label: const Text('SHA-256'),
                  ),
                  TextButton.icon(
                    onPressed: () async {
                      await EngineBridge.deleteModel(m.id);
                      widget.onRefresh();
                    },
                    icon: Icon(Icons.delete_outline_rounded, size: 18, color: cs.error),
                    label: Text('Remove', style: TextStyle(color: cs.error)),
                  ),
                ] else ...[
                  FilledButton.tonalIcon(
                    onPressed: () => EngineBridge.startDownload([m.id]),
                    icon: const Icon(Icons.download_rounded, size: 17),
                    label: Text(m.partialBytes > 0 ? 'Resume' : 'Download'),
                  ),
                  const SizedBox(width: 8),
                  OutlinedButton.icon(
                    onPressed: () async {
                      final res = await EngineBridge.importOnnxFile(m.id);
                      if (res['ok'] == true) {
                        widget.onRefresh();
                      } else if (context.mounted && res['cancelled'] != true) {
                        ScaffoldMessenger.of(context).showSnackBar(
                          SnackBar(content: Text(res['error']?.toString() ?? 'Import failed')),
                        );
                      }
                    },
                    icon: const Icon(Icons.folder_open_rounded, size: 17),
                    label: const Text('Import'),
                  ),
                ],
              ],
            ),
          ],
        ),
      ),
    );
  }
}
