import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';

class ModelsHubScreen extends StatefulWidget {
  final ModelsSnapshot snapshot;
  final AppSettingsModel settings;
  final VoidCallback onRefresh;

  const ModelsHubScreen({
    super.key,
    required this.snapshot,
    required this.settings,
    required this.onRefresh,
  });

  @override
  State<ModelsHubScreen> createState() => _ModelsHubScreenState();
}

class _ModelsHubScreenState extends State<ModelsHubScreen> {
  final TextEditingController _mirrorCtrl = TextEditingController();
  bool _mirrorLoaded = false;
  String _selectedCategory = 'all';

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
          // Storage Summary Card
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Row(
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
                          'Installed: ${snap.models.where((m) => m.installed).length}/${snap.models.length} models · ${_fmtSize(snap.totalInstalledBytes)}',
                          style: TextStyle(fontSize: 12.5, color: cs.onSurfaceVariant),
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
