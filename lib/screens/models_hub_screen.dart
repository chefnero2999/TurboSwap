import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../services/engine_bridge.dart';

class ModelsHubScreen extends StatefulWidget {
  final bool isVisible;
  final ModelsSnapshot snapshot;
  final AppSettingsModel settings;
  final VoidCallback onRefresh;
  final Future<void> Function(Map<String, dynamic> patch) onUpdateSettings;

  const ModelsHubScreen({
    super.key,
    this.isVisible = true,
    required this.snapshot,
    required this.settings,
    required this.onRefresh,
    required this.onUpdateSettings,
  });

  @override
  State<ModelsHubScreen> createState() => _ModelsHubScreenState();
}

/// The Model Hub's answer to "can I render right now?", at the top where the question is asked.
///
/// Split out of the storage card so there is exactly one place that decides how readiness reads.
/// Both halves are shown at once - core stack and V2 imports - because they fail independently
/// and a page that reports one as if it were the whole answer is how a user ends up on the
/// render tab with a missing model.
class _ReadinessCard extends StatelessWidget {
  const _ReadinessCard({
    required this.ready,
    required this.installed,
    required this.total,
    required this.totalBytes,
    required this.missing,
    required this.v2Installed,
    required this.onImportV2,
  });

  final bool ready;
  final int installed;
  final int total;
  final int totalBytes;
  final String missing;
  final bool v2Installed;
  final Future<void> Function() onImportV2;

  static String _fmt(int bytes) {
    if (bytes <= 0) return '0 B';
    if (bytes < 1024 * 1024) return '${(bytes / 1024).toStringAsFixed(0)} KB';
    if (bytes < 1024 * 1024 * 1024) {
      return '${(bytes / (1024 * 1024)).toStringAsFixed(1)} MB';
    }
    return '${(bytes / (1024 * 1024 * 1024)).toStringAsFixed(2)} GB';
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final good = const Color(0xFF10B981);
    final tone = ready ? good : cs.primary;

    return Card(
      key: const ValueKey('models-readiness'),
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
                    color: tone.withValues(alpha: 0.16),
                    borderRadius: BorderRadius.circular(14),
                  ),
                  child: Icon(
                    ready ? Icons.verified_rounded : Icons.priority_high_rounded,
                    color: tone,
                  ),
                ),
                const SizedBox(width: 14),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        ready ? 'Ready to render' : 'Cannot render yet',
                        style: const TextStyle(
                          fontSize: 15.5,
                          fontWeight: FontWeight.w800,
                        ),
                      ),
                      const SizedBox(height: 2),
                      Text(
                        ready
                            ? 'Core stack complete · $installed/$total models · ${_fmt(totalBytes)}'
                            : 'Missing core: $missing',
                        style: TextStyle(
                          fontSize: 12.2,
                          color: cs.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ),
            const SizedBox(height: 12),
            // V2 is a separate install; saying so here saves a trip to the V2 tab to find out.
            Row(
              children: [
                Icon(
                  v2Installed ? Icons.check_circle_rounded : Icons.info_outline_rounded,
                  size: 16,
                  color: v2Installed ? good : cs.onSurfaceVariant,
                ),
                const SizedBox(width: 6),
                Expanded(
                  child: Text(
                    v2Installed
                        ? 'V2 models installed privately'
                        : 'V2 models not imported (needed only for the V2 tab)',
                    style: const TextStyle(fontSize: 12.2),
                  ),
                ),
                if (!v2Installed)
                  TextButton(
                    onPressed: () => onImportV2(),
                    child: const Text('Import'),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _ModelsHubScreenState extends State<ModelsHubScreen> {

  static const _v2Channel = MethodChannel('com.neroturbo.swap/v2');
  Map<dynamic, dynamic> _v2Status = const {};
  Map<dynamic, dynamic>? _storage;
  bool _v2Busy = false;
  String? _v2BusyMethod;
  Timer? _v2Poll;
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
  void initState() {
    super.initState();
    _refreshV2();
    _refreshStorage();
  }

  /// Offers a snapshot before anything that could cost the user their models.
  ///
  /// The user lost every model to an uninstall that a signature change forced, then had to
  /// re-download the lot. The models are a download, not a derived artefact, so the cheap
  /// protection is to make keeping a copy one tap and to say plainly where it goes.
  Future<void> _offerModelSnapshot() async {
    bool wants = false;
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Keep a copy of the models?'),
        content: const Text(
          'Uninstalling the app deletes its models. A snapshot saves the same ZIP as '
          '"Back up V2 models", so a reinstall can restore it without downloading again. '
          '\n\nIt goes to the app\'s own folder. Copy it out before uninstalling.',
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Not now')),
          FilledButton(
            onPressed: () {
              wants = true;
              Navigator.pop(ctx);
            },
            child: const Text('Save a copy'),
          ),
        ],
      ),
    );
    if (!wants || !mounted) return;
    try {
      final r = await EngineBridge.writeModelSnapshot();
      if (!mounted) return;
      final path = r['path']?.toString();
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            r['ok'] == true
                ? 'Snapshot written. Copy it out of the app folder: $path'
                : 'Snapshot failed: ${r['error']}',
          ),
          duration: const Duration(seconds: 8),
        ),
      );
    } catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text('Snapshot failed: $e')));
      }
    }
  }

  // The provider self-test used to live here. It only ever told you about backends, not about
  // the models on this screen, and it runs a full swap — which is not something to trigger by
  // tapping a speedometer icon on a download page. It is in Lab under Provider diagnostics.

  Future<void> _refreshStorage() async {
    try {
      final value = await const MethodChannel('com.neroturbo.swap/engine')
          .invokeMapMethod<dynamic, dynamic>('storageOverview');
      if (mounted) setState(() => _storage = value);
    } on PlatformException {
      if (mounted) setState(() => _storage = null);
    } on MissingPluginException {
      if (mounted) setState(() => _storage = null);
    }
  }

  Future<void> _refreshV2() async {
    try {
      final value = await _v2Channel.invokeMapMethod<dynamic, dynamic>(
        'modelStatus',
      );
      if (mounted && value != null) setState(() => _v2Status = value);
    } on PlatformException {
      /* Status remains unknown. */
    } on MissingPluginException {
      /* Unsupported platform. */
    }
  }

  Future<void> _v2Action(String method) async {
    if (_v2Busy) return;
    setState(() {
      _v2Busy = true;
      _v2BusyMethod = method;
    });
    _v2Poll = Timer.periodic(const Duration(seconds: 1), (_) => _refreshV2());
    try {
      final result = await _v2Channel.invokeMapMethod<dynamic, dynamic>(method);
      if (mounted && result?['ok'] == true) {
        final message = switch (method) {
          'exportModelArchive' =>
            'V2 backup saved. Keep this ZIP to restore after uninstalling.',
          'importProtectionModel' || 'downloadProtectionModel' => 'Foreground model installed and verified. Enable it in V2 video settings.',
          'deleteProtectionModel' => 'Foreground model removed.',
          _ => 'V2 models installed and verified.',
        };
        ScaffoldMessenger.of(context)
            .showSnackBar(SnackBar(content: Text(message)));
      }
    } on PlatformException catch (e) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(e.message ?? 'V2 model operation failed.')),
        );
      }
    } on MissingPluginException {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('V2 model tools are unavailable.')),
        );
      }
    } finally {
      _v2Poll?.cancel();
      await _refreshV2();
      await _refreshStorage();
      if (mounted) {
        setState(() {
          _v2Busy = false;
          _v2BusyMethod = null;
        });
      }
    }
  }

  Future<void> _downloadForeground() async {
    if (_v2Busy) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Download foreground model?'),
        content: const Text(
          'About 67 MiB from CountFloyd on Hugging Face. Usage rights are unverified, so download '
          'only if you are allowed to use it. It may miss objects and flicker. No photos are '
          'uploaded.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('Download'),
          ),
        ],
      ),
    );
    if (confirmed == true && mounted) {
      await _v2Action('downloadProtectionModel');
    }
  }

  Future<void> _removeForeground() async {
    if (_v2Busy) return;
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: const Text('Remove foreground model?'),
        content: const Text(
          'Only the optional foreground model is removed, not your V2 face-swap models or media.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('Remove'),
          ),
        ],
      ),
    );
    if (confirmed == true && mounted) await _v2Action('deleteProtectionModel');
  }

  @override
  void didUpdateWidget(covariant ModelsHubScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.isVisible && !oldWidget.isVisible) {
      _refreshV2();
      _refreshStorage();
    }
    if (!_mirrorLoaded && widget.snapshot.mirrorUrl.isNotEmpty) {
      _mirrorCtrl.text = widget.snapshot.mirrorUrl;
      _mirrorLoaded = true;
    }
  }

  @override
  void dispose() {
    _v2Poll?.cancel();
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
      if (widget.settings.activeSwapper == 'auto') {
        return m.id == 'hififace' && m.installed;
      }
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
    final missingCore = snap.models
        .where((m) => m.role == 'required' && !m.installed)
        .toList();

    return Scaffold(
      appBar: AppBar(
        title: const Text('Models Hub'),
        actions: [
          if (missingCore.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(right: 8),
              child: FilledButton.tonalIcon(
                onPressed: () => EngineBridge.startDownload(
                  missingCore.map((m) => m.id).toList(),
                ),
                icon: const Icon(Icons.download_rounded, size: 17),
                label: const Text('Core Stack'),
              ),
            ),
          IconButton(
            tooltip: 'Refresh Status',
            onPressed: () {
              widget.onRefresh();
              _refreshV2();
              _refreshStorage();
            },
            icon: const Icon(Icons.refresh_rounded),
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(16, 4, 16, 28),
        children: [
          // ---- The one question this page exists to answer -----------------------------------
          // It used to be the second card, so the first thing on screen was an import card for
          // models most people already have. "Can I render right now?" is answered first and in
          // one line, and the download/import cards below are the fix when the answer is no.
          _ReadinessCard(
            ready: snap.coreReady,
            installed: snap.models.where((m) => m.installed).length,
            total: snap.models.length,
            totalBytes: snap.totalInstalledBytes,
            missing: snap.missingCore.isNotEmpty
                ? snap.missingCore.join(', ')
                : 'ArcFace + Core Swapper',
            v2Installed: _v2Status['installed'] == true,
            onImportV2: () => _v2Action('importModelArchive'),
          ),
          const SizedBox(height: 20),
          Row(
            children: [
              Icon(Icons.inventory_2_rounded, size: 17, color: cs.primary),
              const SizedBox(width: 8),
              const Expanded(
                child: Text(
                  'Model stores',
                  style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          // The owner's complaint: a verdict, a set of actions and a catalogue all looked
          // identical, so the page had no shape to read. The verdict stays alone at the top,
          // everything you can DO to a store is under this heading, and the catalogue below has
          // its own. Nothing was moved between cards; only the grouping became visible.
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'V2 face-swap models',
                    style: Theme.of(context).textTheme.titleMedium,
                  ),
                  const SizedBox(height: 6),
                  Text(
                    _v2Status['installed'] == true
                        ? 'Installed privately · checked before rendering'
                        : 'Import the V2 ZIP to install the three models (about 279 MiB)',
                  ),
                  const Text(
                    'This app does not host the V2 models. Import the ZIP that came with your '
                    'copy, and keep it as a backup. Nothing downloads here.',
                    style: TextStyle(fontSize: 12),
                  ),
                  const SizedBox(height: 8),
                  if (_v2Busy &&
                      _v2BusyMethod != 'downloadProtectionModel' &&
                      _v2BusyMethod != 'importProtectionModel' &&
                      _v2BusyMethod != 'deleteProtectionModel') ...[
                    LinearProgressIndicator(
                      value: (_v2Status['total'] as num? ?? 0) > 0
                          ? ((_v2Status['bytes'] as num? ?? 0) /
                                    (_v2Status['total'] as num))
                                .clamp(0.0, 1.0)
                          : null,
                    ),
                    Text(
                      'Working: ${((_v2Status['bytes'] as num? ?? 0) / 1048576).toStringAsFixed(1)} MiB',
                    ),
                    TextButton(
                      onPressed: () =>
                          _v2Channel.invokeMethod<void>('cancelModelDownload'),
                      child: const Text('Cancel'),
                    ),
                  ],
                  Wrap(
                    spacing: 8,
                    runSpacing: 4,
                    children: [
                      OutlinedButton.icon(
                        onPressed: _v2Busy
                            ? null
                            : () => _v2Action('importModelArchive'),
                        icon: const Icon(Icons.folder_open),
                        label: const Text('Import V2 ZIP'),
                      ),
                      if (_v2Status['installed'] == true)
                        OutlinedButton.icon(
                          onPressed: _v2Busy
                              ? null
                              : () => _v2Action('exportModelArchive'),
                          icon: const Icon(Icons.save_alt),
                          label: const Text('Back up V2 models'),
                        ),
                    ],
                  ),
                  const Text(
                    'Import accepts the V2 model ZIP. Choose it from Downloads; no manual extraction needed.',
                    style: TextStyle(fontSize: 12),
                  ),
                  const SizedBox(height: 4),
                  Align(
                    alignment: Alignment.centerLeft,
                    child: TextButton.icon(
                      onPressed: _v2Busy ? null : _offerModelSnapshot,
                      icon: const Icon(Icons.shield_outlined, size: 18),
                      label: const Text('Save a copy before uninstalling'),
                    ),
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'V2 foreground protection model',
                    style: Theme.of(context).textTheme.titleMedium,
                  ),
                  const SizedBox(height: 6),
                  Text(
                    _v2Status['protectionPresent'] == true
                        ? 'Installed · verified again before each render'
                        : 'Not installed · optional · about 67 MiB',
                  ),
                  const Text(
                    'Experimental video mask that keeps objects in front of the face. It can miss them or flicker.',
                    style: TextStyle(fontSize: 12),
                  ),
                  const Text(
                    'Source: CountFloyd XSeg on Hugging Face. Rights are unverified.',
                    style: TextStyle(fontSize: 12),
                  ),
                  if (_v2BusyMethod == 'downloadProtectionModel') ...[
                    const LinearProgressIndicator(),
                    const Text('Downloading and verifying foreground model…'),
                    TextButton(
                      onPressed: () =>
                          _v2Channel.invokeMethod<void>('cancelModelDownload'),
                      child: const Text('Cancel foreground download'),
                    ),
                  ],
                  const SizedBox(height: 8),
                  Wrap(
                    spacing: 8,
                    runSpacing: 4,
                    children: [
                      FilledButton.tonalIcon(
                        onPressed: _v2Busy ? null : _downloadForeground,
                        icon: const Icon(Icons.download_rounded),
                        label: Text(
                          _v2Status['protectionPresent'] == true
                              ? 'Re-download foreground model'
                              : 'Download foreground model',
                        ),
                      ),
                      OutlinedButton.icon(
                        onPressed: _v2Busy
                            ? null
                            : () => _v2Action('importProtectionModel'),
                        icon: const Icon(Icons.folder_open),
                        label: const Text('Import foreground model'),
                      ),
                      if (_v2Status['protectionPresent'] == true)
                        TextButton.icon(
                          onPressed: _v2Busy ? null : _removeForeground,
                          icon: const Icon(Icons.delete_outline),
                          label: const Text('Remove foreground model'),
                        ),
                    ],
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),

          Card(
            child: Padding(
              padding: const EdgeInsets.all(16),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'Private storage overview',
                    style: Theme.of(context).textTheme.titleMedium,
                  ),
                  const SizedBox(height: 6),
                  if (_storage == null)
                    const Text(
                      'Storage usage unavailable; refresh to try again.',
                    )
                  else ...[
                    Text(
                      'App Gallery: ${_fmtSize((_storage!['galleryBytes'] as num? ?? 0).toInt())}',
                    ),
                    Text(
                      'Original engine model folder: ${_fmtSize((_storage!['modelBytes'] as num? ?? 0).toInt())}',
                    ),
                    Text(
                      'V2 model folder: ${_fmtSize((_storage!['v2ModelBytes'] as num? ?? 0).toInt())}',
                    ),
                    const Text(
                      'Counts files in these two private folders, including Gallery trash and temp files. '
                      'Nothing is deleted.',
                      style: TextStyle(fontSize: 11),
                    ),
                  ],
                ],
              ),
            ),
          ),
          const SizedBox(height: 12),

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
                          color:
                              (snap.coreReady
                                      ? const Color(0xFF10B981)
                                      : cs.primary)
                                  .withValues(alpha: 0.16),
                          borderRadius: BorderRadius.circular(14),
                        ),
                        child: Icon(
                          snap.coreReady
                              ? Icons.verified_rounded
                              : Icons.hub_rounded,
                          color: snap.coreReady
                              ? const Color(0xFF10B981)
                              : cs.primary,
                        ),
                      ),
                      const SizedBox(width: 14),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              snap.coreReady
                                  ? 'Neural Engine Ready'
                                  : 'Core Models Required',
                              style: const TextStyle(
                                fontSize: 15.5,
                                fontWeight: FontWeight.w800,
                              ),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              snap.coreReady
                                  ? 'Installed: ${snap.models.where((m) => m.installed).length}/${snap.models.length} models · ${_fmtSize(snap.totalInstalledBytes)}'
                                  : 'Missing core: ${snap.missingCore.isNotEmpty ? snap.missingCore.join(", ") : "ArcFace + Core Swapper"}',
                              style: TextStyle(
                                fontSize: 12.2,
                                color: cs.onSurfaceVariant,
                              ),
                            ),
                          ],
                        ),
                      ),
                      OutlinedButton.icon(
                        onPressed: () async {
                          final res = await EngineBridge.importOnnxFile();
                          if (res['ok'] == true) {
                            widget.onRefresh();
                          } else if (context.mounted &&
                              res['cancelled'] != true) {
                            ScaffoldMessenger.of(context).showSnackBar(
                              SnackBar(
                                content: Text(
                                  res['error']?.toString() ?? 'Import failed',
                                ),
                              ),
                            );
                          }
                        },
                        icon: const Icon(Icons.upload_file_rounded, size: 17),
                        label: const Text('Import'),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  SwitchListTile(
                    dense: true,
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Wi-Fi Only Downloads'),
                    value: widget.settings.wifiOnlyDownloads,
                    onChanged: (v) =>
                        widget.onUpdateSettings({'wifiOnlyDownloads': v}),
                  ),
                  SwitchListTile(
                    dense: true,
                    contentPadding: EdgeInsets.zero,
                    title: const Text('Strict Offline'),
                    value: widget.settings.strictOfflineMode,
                    onChanged: (v) =>
                        widget.onUpdateSettings({'strictOfflineMode': v}),
                  ),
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
                      Icon(
                        Icons.inventory_2_rounded,
                        size: 17,
                        color: cs.primary,
                      ),
                      const SizedBox(width: 7),
                      const Expanded(
                        child: Text(
                          'One-Tap Model Bundles',
                          style: TextStyle(
                            fontSize: 13.5,
                            fontWeight: FontWeight.w800,
                          ),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: [
                      FilledButton.tonalIcon(
                        onPressed: () =>
                            _downloadBundle('starter', 'Starter Pack'),
                        icon: const Icon(Icons.flash_on_rounded, size: 16),
                        label: const Text('Starter Pack'),
                      ),
                      FilledButton.tonalIcon(
                        onPressed: () =>
                            _downloadBundle('video_fast', 'Video Speed Pack'),
                        icon: const Icon(Icons.movie_filter_rounded, size: 16),
                        label: const Text('Video Speed'),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          ),
          const SizedBox(height: 20),
          Divider(height: 1, color: cs.outlineVariant.withValues(alpha: 0.5)),
          const SizedBox(height: 16),

          // ---- Catalogue ------------------------------------------------------------------
          // This row used to float between two cards with no heading, so it read as a second
          // tab bar - the owner's "these chips look like navigation" complaint. It is a filter
          // over one list, so it now sits under a heading that says so, and the count makes the
          // filter's effect visible without scrolling to the end.
          Row(
            children: [
              Icon(Icons.grid_view_rounded, size: 17, color: cs.primary),
              const SizedBox(width: 8),
              // Expanded, not a bare Text: at 320 px with the system text at 1.25x the heading
              // plus the count overflowed the row by 38 px. The count keeps its own space.
              const Expanded(
                child: Text(
                  'Model catalogue',
                  style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800),
                ),
              ),
              Text(
                '${filtered.length}',
                style: TextStyle(
                  fontSize: 12.5,
                  fontWeight: FontWeight.w700,
                  color: cs.onSurfaceVariant,
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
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
                    onSelected: (_) =>
                        setState(() => _selectedCategory = cat.$1),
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
              title: const Text(
                'Custom Mirror / Quantized Release URL',
                style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w700),
              ),
              subtitle: Text(
                _mirrorCtrl.text.isEmpty
                    ? 'Default: Hugging Face (facefusion)'
                    : _mirrorCtrl.text,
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
                          hintText:
                              'https://github.com/.../releases/download/models',
                          isDense: true,
                          border: OutlineInputBorder(),
                        ),
                      ),
                      const SizedBox(height: 10),
                      Row(
                        children: [
                          FilledButton.tonal(
                            onPressed: () async {
                              await EngineBridge.setMirrorUrl(
                                _mirrorCtrl.text.trim(),
                              );
                              widget.onRefresh();
                              if (context.mounted) {
                                ScaffoldMessenger.of(context).showSnackBar(
                                  const SnackBar(
                                    content: Text('Mirror URL saved'),
                                  ),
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

  Widget _buildModelCard(
    BuildContext context,
    ColorScheme cs,
    ModelCatalogEntry m,
  ) {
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
                    style: const TextStyle(
                      fontSize: 15,
                      fontWeight: FontWeight.w800,
                    ),
                  ),
                ),
                if (active)
                  Container(
                    margin: const EdgeInsets.only(right: 6),
                    padding: const EdgeInsets.symmetric(
                      horizontal: 8,
                      vertical: 3,
                    ),
                    decoration: BoxDecoration(
                      color: const Color(0xFF10B981).withValues(alpha: 0.16),
                      borderRadius: BorderRadius.circular(999),
                    ),
                    child: const Text(
                      'ACTIVE',
                      style: TextStyle(
                        fontSize: 10,
                        fontWeight: FontWeight.w800,
                        color: Color(0xFF10B981),
                      ),
                    ),
                  ),
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 8,
                    vertical: 3,
                  ),
                  decoration: BoxDecoration(
                    color: badgeColor.withValues(alpha: 0.14),
                    borderRadius: BorderRadius.circular(999),
                  ),
                  child: Text(
                    m.role.toUpperCase(),
                    style: TextStyle(
                      fontSize: 10,
                      fontWeight: FontWeight.w800,
                      color: badgeColor,
                    ),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 4),
            Text(
              m.subtitle,
              style: TextStyle(fontSize: 12.5, color: cs.onSurfaceVariant),
            ),
            const SizedBox(height: 6),
            Text(
              '${m.installed ? m.installedFile : m.primaryFile} · ${_fmtSize(m.installed ? m.installedBytes : m.expectedBytes)} · ${m.license}',
              style: TextStyle(
                fontSize: 11,
                color: cs.onSurfaceVariant.withValues(alpha: 0.85),
              ),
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
                style: TextStyle(
                  fontSize: 11.5,
                  fontWeight: FontWeight.w600,
                  color: cs.primary,
                ),
              ),
            ],
            if (m.error.isNotEmpty) ...[
              const SizedBox(height: 8),
              Container(
                width: double.infinity,
                padding: const EdgeInsets.symmetric(
                  horizontal: 10,
                  vertical: 7,
                ),
                decoration: BoxDecoration(
                  color: cs.errorContainer.withValues(alpha: 0.45),
                  borderRadius: BorderRadius.circular(10),
                ),
                child: Row(
                  children: [
                    Icon(
                      Icons.error_outline_rounded,
                      size: 16,
                      color: cs.error,
                    ),
                    const SizedBox(width: 6),
                    Expanded(
                      child: Text(
                        m.error,
                        style: TextStyle(
                          fontSize: 11.3,
                          color: cs.error,
                          fontWeight: FontWeight.w600,
                        ),
                      ),
                    ),
                  ],
                ),
              ),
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
                  const Icon(
                    Icons.check_circle_rounded,
                    color: Color(0xFF10B981),
                    size: 18,
                  ),
                  const SizedBox(width: 6),
                  const Text(
                    'Installed',
                    style: TextStyle(
                      fontWeight: FontWeight.w700,
                      color: Color(0xFF10B981),
                    ),
                  ),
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
                    icon: Icon(
                      Icons.delete_outline_rounded,
                      size: 18,
                      color: cs.error,
                    ),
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
                          SnackBar(
                            content: Text(
                              res['error']?.toString() ?? 'Import failed',
                            ),
                          ),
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
