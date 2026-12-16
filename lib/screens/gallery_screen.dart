import 'dart:convert';
import 'dart:io';
import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';
import '../widgets/ab_compare_page.dart';
import '../widgets/inline_video_player.dart';
import '../widgets/result_details_sheet.dart';
import '../widgets/zoom_lightbox.dart';

class GalleryVaultScreen extends StatefulWidget {
  final AppSettingsModel settings;
  final bool isVisible;
  final Future<void> Function(Map<String, dynamic> patch) onUpdateSettings;
  final ValueChanged<StudioSnapshot> onSendPhotoToStudio;
  final VoidCallback? onSendVideoToEditor;
  final VoidCallback onJumpToStudio;
  final ValueChanged<Map<String, dynamic>>? onReusePhotoRecipe;
  final ValueChanged<Map<String, dynamic>>? onReuseVideoRecipe;

  const GalleryVaultScreen({
    super.key,
    required this.settings,
    this.isVisible = false,
    required this.onUpdateSettings,
    required this.onSendPhotoToStudio,
    this.onSendVideoToEditor,
    required this.onJumpToStudio,
    this.onReusePhotoRecipe,
    this.onReuseVideoRecipe,
  });

  @override
  State<GalleryVaultScreen> createState() => GalleryVaultScreenState();
}

class GalleryVaultScreenState extends State<GalleryVaultScreen> {
  List<VaultItemModel> _items = const [];
  int _totalBytes = 0;
  String _filter = 'all'; // 'all' | 'photo' | 'video' | 'gif' | 'favorites' | 'partial' | 'trash'
  String _folderFilter = 'All Folders';
  String _searchQuery = '';
  bool _loading = true;
  bool _unlocked = false;
  bool _selectMode = false;
  final Set<String> _selectedIds = {};
  final TextEditingController _pinCtrl = TextEditingController();
  final TextEditingController _searchCtrl = TextEditingController();

  bool get _lockActive => widget.settings.vaultPinSet && !_unlocked;

  @override
  void initState() {
    super.initState();
    _unlocked = !widget.settings.vaultPinSet;
    _syncSecureScreen();
    refresh();
  }

  @override
  void didUpdateWidget(covariant GalleryVaultScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.isVisible != widget.isVisible ||
        oldWidget.settings.vaultPinSet != widget.settings.vaultPinSet) {
      _syncSecureScreen();
    }
  }

  void _syncSecureScreen() {
    // Build 121 (owner decision): the gallery tab is no longer capture-blocked. FLAG_SECURE used
    // to be set while the gallery was visible and unlocked, which also suppressed the recent-apps
    // thumbnail and made screenshots of vault items impossible. The vault PIN, the encryption and
    // the locked screen are separate and untouched. Keep the call itself so the flag is always
    // CLEARED on the way in and out - a stale flag from an earlier visit must not survive over
    // the rest of the app.
    EngineBridge.setSecureScreen(false);
  }

  @override
  void dispose() {
    EngineBridge.setSecureScreen(false);
    _pinCtrl.dispose();
    _searchCtrl.dispose();
    super.dispose();
  }

  Future<void> refresh() async {
    final res = await EngineBridge.getVaultItems();
    if (!mounted) return;
    setState(() {
      _items = res.items;
      _totalBytes = res.totalBytes;
      _loading = false;
    });
  }


  Future<void> _unlockPin() async {
    final r = await EngineBridge.verifyVaultPin(_pinCtrl.text.trim());
    if (!mounted) return;
    if (r.ok) {
      _pinCtrl.clear();
      setState(() => _unlocked = true);
      _syncSecureScreen();
      return;
    }
    // Slowing down, never locking out: the message is about how long to wait, not about
    // access being denied. There is no state in which this app refuses the correct PIN.
    final msg = r.waitSeconds > 0
        ? 'Too many tries. Wait ${r.waitSeconds}s, then try again.'
        : (r.attemptsLeft > 0
            ? 'Incorrect Vault PIN. ${r.attemptsLeft} ${r.attemptsLeft == 1 ? 'try' : 'tries'} before a short wait.'
            : 'Incorrect Vault PIN');
    ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(msg)));
  }

  String _fmtBytes(int bytes) {
    if (bytes <= 0) return '0 MB';
    final mb = bytes / (1024 * 1024);
    return '${mb.toStringAsFixed(mb >= 10 ? 1 : 2)} MB';
  }

  String _fmtTime(int ms) {
    if (ms <= 0) return '';
    final dt = DateTime.fromMillisecondsSinceEpoch(ms);
    final hh = dt.hour.toString().padLeft(2, '0');
    final mm = dt.minute.toString().padLeft(2, '0');
    return '${dt.month}/${dt.day} $hh:$mm';
  }

  Map<String, dynamic> _effectiveMeta(VaultItemModel it) {
    if (it.meta.isNotEmpty) return it.meta;
    return {
      'kind': it.type == 'video' || it.type == 'gif' ? 'video' : 'photo',
      'operation': it.title,
      'stats': {
        'subtitle': it.subtitle,
        'sizeBytes': it.sizeBytes,
        'createdAtMs': it.createdAtMs,
      },
    };
  }

  Future<void> _savePhotoMetaAsPreset(String name, Map<String, dynamic> meta) async {
    List<Map<String, dynamic>> current = [];
    try {
      final raw = widget.settings.studioRecipesJson;
      if (raw.trim().isNotEmpty) {
        final decoded = jsonDecode(raw);
        if (decoded is List) {
          current = decoded.whereType<Map>().map((e) => Map<String, dynamic>.from(e)).toList();
        }
      }
    } catch (_) {}
    final s = meta['settings'] is Map ? (meta['settings'] as Map) : const <dynamic, dynamic>{};
    final updated = [
      ...current,
      {
        'name': name,
        'skinMatch': (s['skinMatch'] as num?)?.toDouble() ?? widget.settings.defaultSkinMatch,
        'relight': (s['relight'] as num?)?.toDouble() ?? widget.settings.defaultRelight,
        'feather': (s['feather'] as num?)?.toDouble() ?? widget.settings.defaultFeather,
        'antiMosaic': (s['antiMosaic'] as num?)?.toDouble() ?? widget.settings.defaultAntiMosaic,
        'restoreStrength': (s['restoreStrength'] as num?)?.toDouble() ?? widget.settings.defaultRestoreStrength,
        'identityBlend': (s['identityBlend'] as num?)?.toDouble() ?? widget.settings.defaultIdentityBlend,
        'maskExpand': (s['maskExpand'] as num?)?.toDouble() ?? widget.settings.defaultMaskExpand,
        'gazePreserve': (s['gazePreserve'] as num?)?.toDouble() ?? widget.settings.defaultGazePreserve,
        'hdRestore': s['hdRestore'] != false,
        'keepOcclusion': s['keepOcclusion'] != false,
        'gradePreset': s['gradePreset']?.toString() ?? 'none',
        'gradeParams': List<double>.filled(24, 0.0),
      },
    ];
    await widget.onUpdateSettings({'studioRecipesJson': jsonEncode(updated)});
  }

  Future<void> _promptSavePhotoMetaAsPreset(Map<String, dynamic> meta) async {
    final ctrl = TextEditingController();
    final name = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Save as Studio Recipe'),
        content: TextField(
          controller: ctrl,
          autofocus: true,
          decoration: const InputDecoration(
            labelText: 'Preset Name',
            hintText: 'e.g. Natural Studio Look',
            border: OutlineInputBorder(),
          ),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Cancel')),
          FilledButton(onPressed: () => Navigator.pop(ctx, ctrl.text.trim()), child: const Text('Save')),
        ],
      ),
    );
    ctrl.dispose();
    if (name == null || name.isEmpty) return;
    await _savePhotoMetaAsPreset(name, meta);
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text('Saved preset "$name" to Studio Recipes')),
    );
  }

  void _openItemDetails(VaultItemModel it) {
    final m = _effectiveMeta(it);
    final isPhoto = it.type == 'photo';
    final hasSettings = m['settings'] is Map && (m['settings'] as Map).isNotEmpty;
    ResultDetailsSheet.show(
      context,
      title: it.title,
      subtitle: it.subtitle.isNotEmpty ? it.subtitle : '${it.folder} · ${_fmtBytes(it.sizeBytes)}',
      type: it.type,
      meta: m,
      onReuseSettings: hasSettings
          ? (meta) {
              if (isPhoto) {
                widget.onReusePhotoRecipe?.call(meta);
              } else {
                widget.onReuseVideoRecipe?.call(meta);
              }
            }
          : null,
      onSaveAsPreset: (isPhoto && hasSettings) ? _promptSavePhotoMetaAsPreset : null,
    );
  }

  void _openAbCompare() {
    if (_selectedIds.length != 2) return;
    final picked = _items.where((e) => _selectedIds.contains(e.id)).toList();
    if (picked.length != 2) return;
    if (picked[0].type != 'photo' || picked[1].type != 'photo') {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Select 2 photos to compare side-by-side')),
      );
      return;
    }
    Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => AbComparePage(itemA: picked[0], itemB: picked[1]),
      ),
    );
  }

  /// One delete entry point: choose Trash or Delete permanently, or cancel.
  ///
  /// Two side-by-side trash/delete-forever buttons were too easy to mis-tap and put the
  /// irreversible action right next to the reversible one. Now a single button opens a sheet
  /// that spells out both outcomes, and the destructive one is tinted and worded as final.
  ///
  /// Returns 'trash', 'delete', or null.
  Future<String?> _askDeleteAction(String title) async {
    return showModalBottomSheet<String>(
      context: context,
      showDragHandle: true,
      builder: (ctx) {
        final cs = Theme.of(ctx).colorScheme;
        return SafeArea(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Padding(
                padding: const EdgeInsets.fromLTRB(20, 0, 20, 4),
                child: Text(title,
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    style: const TextStyle(fontWeight: FontWeight.w800, fontSize: 15)),
              ),
              Padding(
                padding: const EdgeInsets.fromLTRB(20, 0, 20, 12),
                child: Text('What should happen to it?',
                    style: TextStyle(fontSize: 12.5, color: cs.onSurfaceVariant)),
              ),
              ListTile(
                leading: Icon(Icons.delete_outline_rounded, color: cs.primary),
                title: const Text('Trash'),
                subtitle: const Text('Moves it to the Trash tab. You can restore it later.'),
                onTap: () => Navigator.pop(ctx, 'trash'),
              ),
              ListTile(
                leading: Icon(Icons.delete_forever_rounded, color: cs.error),
                title: Text('Delete', style: TextStyle(color: cs.error, fontWeight: FontWeight.w800)),
                subtitle: const Text('Removes it and its file for good. This cannot be undone.'),
                onTap: () => Navigator.pop(ctx, 'delete'),
              ),
              const SizedBox(height: 6),
              Padding(
                padding: const EdgeInsets.fromLTRB(16, 0, 16, 14),
                child: TextButton(
                  onPressed: () => Navigator.pop(ctx),
                  child: const Text('Cancel'),
                ),
              ),
            ],
          ),
        );
      },
    );
  }

  /// One confirm for an action that can only go one way.
  ///
  /// Used where Trash is not a valid choice — an item already in Trash, or a permanent delete
  /// chosen from a menu that only offers that. The generic Trash-or-delete sheet is right when
  /// both outcomes are possible and wrong when only one is.
  Future<bool> _confirmPermanentDelete(List<String> what) async {
    final label = what.length == 1 ? what.first : '${what.length} items';
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Delete permanently?'),
        content: Text(
          '$label will be removed, along with the file. This cannot be undone.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: Theme.of(ctx).colorScheme.error,
              foregroundColor: Theme.of(ctx).colorScheme.onError,
            ),
            onPressed: () => Navigator.pop(ctx, true),
            child: const Text('Delete'),
          ),
        ],
      ),
    );
    return ok == true;
  }

  /// Applies the chosen action to one item.
  Future<void> _applyDelete(String id, String? action) async {
    if (action == 'trash') {
      await EngineBridge.setVaultTrashed(id, true);
    } else if (action == 'delete') {
      await EngineBridge.deleteVaultItem(id);
    } else {
      return;
    }
    refresh();
  }

  Future<void> _exportItem(VaultItemModel item) async {
    final res = await EngineBridge.exportVaultToGallery(item.id);
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          res['ok'] == true
              ? 'Exported ${res['filename']} to Android Gallery'
              : (res['error']?.toString() ?? 'Export failed'),
        ),
      ),
    );
  }

  Future<void> _openItem(VaultItemModel item) async {
    if (_selectMode) {
      setState(() {
        if (_selectedIds.contains(item.id)) {
          _selectedIds.remove(item.id);
        } else {
          _selectedIds.add(item.id);
        }
      });
      return;
    }
    if (item.type == 'video') {
      await showModalBottomSheet(
        context: context,
        isScrollControlled: true,
        builder: (ctx) {
          final cs = Theme.of(ctx).colorScheme;
          return SafeArea(
            child: Padding(
              padding: const EdgeInsets.fromLTRB(16, 8, 16, 20),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(Icons.movie_rounded, color: cs.primary),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          item.title,
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(fontSize: 15.5, fontWeight: FontWeight.w800),
                        ),
                      ),
                      IconButton(
                        onPressed: () => Navigator.pop(ctx),
                        icon: const Icon(Icons.close_rounded),
                      ),
                    ],
                  ),
                  const SizedBox(height: 8),
                  InlineVideoPlayer(
                    source: item.filePath,
                    height: 220,
                  ),
                  TextButton.icon(
                    onPressed: () => Navigator.of(ctx).push(
                      MaterialPageRoute(
                        builder: (_) => FullscreenVideoPage(source: item.filePath),
                      ),
                    ),
                    icon: const Icon(Icons.fullscreen_rounded, size: 18),
                    label: const Text('Watch full screen (no need to leave the app)'),
                  ),
                  const SizedBox(height: 12),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: [
                      FilledButton.icon(
                        onPressed: () async {
                          final res = await EngineBridge.sendVaultVideoToEditor(item.id);
                          if (!ctx.mounted) return;
                          Navigator.pop(ctx);
                          if (res['ok'] == true) {
                            widget.onSendVideoToEditor?.call();
                          } else if (mounted) {
                            ScaffoldMessenger.of(context).showSnackBar(
                              SnackBar(content: Text(res['error']?.toString() ?? 'Could not load video')),
                            );
                          }
                        },
                        icon: const Icon(Icons.movie_edit, size: 17),
                        label: const Text('Edit in Video Studio'),
                      ),
                      FilledButton.tonalIcon(
                        onPressed: () {
                          Navigator.pop(ctx);
                          _exportItem(item);
                        },
                        icon: const Icon(Icons.save_alt_rounded, size: 17),
                        label: const Text('Export'),
                      ),
                      OutlinedButton.icon(
                        onPressed: () {
                          Navigator.pop(ctx);
                          EngineBridge.shareVaultItem(item.id);
                        },
                        icon: const Icon(Icons.share_rounded, size: 17),
                        label: const Text('Share'),
                      ),
                      OutlinedButton.icon(
                        onPressed: () {
                          Navigator.pop(ctx);
                          EngineBridge.playVaultVideo(item.id);
                        },
                        icon: const Icon(Icons.open_in_new_rounded, size: 17),
                        label: const Text('External'),
                      ),
                      OutlinedButton.icon(
                        onPressed: () {
                          Navigator.pop(ctx);
                          _openItemDetails(item);
                        },
                        icon: const Icon(Icons.info_outline_rounded, size: 17),
                        label: const Text('Details'),
                      ),
                    ],
                  ),
                ],
              ),
            ),
          );
        },
      );
      return;
    }
    if (item.type == 'gif') {
      final res = await EngineBridge.playVaultVideo(item.id);
      if (!mounted) return;
      if (res['ok'] != true) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(res['error']?.toString() ?? 'Could not open player')),
        );
      }
      return;
    }
    await Navigator.of(context).push(
      MaterialPageRoute(
        builder: (_) => ZoomLightboxPage(
          resultPath: item.filePath,
          origPath: item.origPath.isNotEmpty ? item.origPath : null,
          title: item.title,
          subtitle: item.subtitle,
          onExportGallery: () => _exportItem(item),
          onShare: () => EngineBridge.shareVaultItem(item.id),
        ),
      ),
    );
  }

  Future<void> _batchExportSelected() async {
    if (_selectedIds.isEmpty) return;
    int okCount = 0;
    for (final id in _selectedIds.toList()) {
      final res = await EngineBridge.exportVaultToGallery(id);
      if (res['ok'] == true) okCount++;
    }
    if (!mounted) return;
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text('Exported $okCount/${_selectedIds.length} items to Device Gallery')),
    );
    setState(() {
      _selectMode = false;
      _selectedIds.clear();
    });
  }

  /// Permanent batch delete. Destructive and irreversible, so it asks first and reports how
  /// many actually went, because `deleteVaultItem` can fail per item.
  /// Asks once for the whole selection, then applies it to every selected item.
  Future<void> _batchDeleteSelected() async {
    if (_selectedIds.isEmpty) return;
    final action = await _askDeleteAction('${_selectedIds.length} selected items');
    if (action == 'trash') {
      await _batchTrashSelected();
    } else if (action == 'delete') {
      await _batchDeleteForeverSelected();
    }
  }

  Future<void> _batchDeleteForeverSelected() async {
    if (_selectedIds.isEmpty) return;
    var done = 0;
    for (final id in _selectedIds.toList()) {
      if (await EngineBridge.deleteVaultItem(id)) done++;
    }
    if (!mounted) return;
    setState(() {
      _selectMode = false;
      _selectedIds.clear();
    });
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(content: Text('Permanently deleted $done item${done == 1 ? '' : 's'}')),
    );
    refresh();
  }

  Future<void> _batchShareZipSelected() async {
    if (_selectedIds.isEmpty) return;
    final res = await EngineBridge.exportVaultZip(_selectedIds.toList());
    if (!mounted) return;
    if (res['ok'] != true) {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(res['error']?.toString() ?? 'ZIP export failed')),
      );
    } else {
      setState(() {
        _selectMode = false;
        _selectedIds.clear();
      });
    }
  }

  Future<void> _batchTrashSelected() async {
    if (_selectedIds.isEmpty) return;
    for (final id in _selectedIds.toList()) {
      await EngineBridge.setVaultTrashed(id, true);
    }
    if (!mounted) return;
    setState(() {
      _selectMode = false;
      _selectedIds.clear();
    });
    refresh();
  }

  Future<void> _showItemDetailsMenu(VaultItemModel it) async {
    final titleCtrl = TextEditingController(text: it.title);
    final tagsCtrl = TextEditingController(text: it.tags);
    final folderCtrl = TextEditingController(text: it.folder);
    final action = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Organize Vault Item'),
        content: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                controller: titleCtrl,
                decoration: const InputDecoration(labelText: 'Title', border: OutlineInputBorder()),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: folderCtrl,
                decoration: const InputDecoration(labelText: 'Folder (e.g. Portraits, Reels)', border: OutlineInputBorder()),
              ),
              const SizedBox(height: 10),
              TextField(
                controller: tagsCtrl,
                decoration: const InputDecoration(labelText: 'Tags (comma-separated)', border: OutlineInputBorder()),
              ),
            ],
          ),
        ),
        actions: [
          if (it.trashed)
            TextButton(onPressed: () => Navigator.pop(ctx, 'restore'), child: const Text('Restore'))
          else
            TextButton(onPressed: () => Navigator.pop(ctx, 'trash'), child: const Text('Move to Trash')),
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Cancel')),
          FilledButton(onPressed: () => Navigator.pop(ctx, 'save'), child: const Text('Save')),
        ],
      ),
    );
    if (action == 'trash' || action == 'restore') {
      final ok = await EngineBridge.setVaultTrashed(it.id, action == 'trash');
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(
        content: Text(ok ? (action == 'trash' ? 'Moved to Trash' : 'Restored') : 'Could not update item'),
      ));
      refresh();
    } else if (action == 'save') {
      await EngineBridge.renameVaultItem(it.id, title: titleCtrl.text.trim(), tags: tagsCtrl.text.trim());
      if (folderCtrl.text.trim().isNotEmpty) {
        await EngineBridge.moveVaultFolder(it.id, folderCtrl.text.trim());
      }
      refresh();
    }
  }

  Future<void> _promptBackupDialog({required bool isExport}) async {
    final passCtrl = TextEditingController();
    final pass = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: Text(isExport ? 'Export Encrypted .tsvault Backup' : 'Restore .tsvault Backup'),
        content: TextField(
          controller: passCtrl,
          obscureText: true,
          decoration: const InputDecoration(
            labelText: 'AES-256 Passphrase (min 4 chars)',
            border: OutlineInputBorder(),
          ),
        ),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Cancel')),
          FilledButton(onPressed: () => Navigator.pop(ctx, passCtrl.text), child: Text(isExport ? 'Export' : 'Pick File')),
        ],
      ),
    );
    if (pass == null || pass.length < 4) return;
    if (isExport) {
      final res = await EngineBridge.exportEncryptedVault(pass);
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(res['ok'] == true ? 'Encrypted .tsvault ready' : (res['error']?.toString() ?? 'Export failed'))),
      );
    } else {
      final res = await EngineBridge.importEncryptedVault(pass);
      if (!mounted) return;
      if (res['ok'] == true) {
        refresh();
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('Restored ${res['importedCount'] ?? 0} encrypted items')),
        );
      } else if (res['cancelled'] != true) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(res['error']?.toString() ?? 'Restore failed')),
        );
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;

    if (_lockActive) {
      return Scaffold(
        appBar: AppBar(title: const Text('App Gallery')),
        body: Center(
          child: Padding(
            padding: const EdgeInsets.all(24),
            child: Card(
              child: Padding(
                padding: const EdgeInsets.all(22),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(Icons.lock_rounded, size: 44, color: cs.primary),
                    const SizedBox(height: 12),
                    const Text('Vault Locked', style: TextStyle(fontSize: 19, fontWeight: FontWeight.w800)),
                    const SizedBox(height: 6),
                    Text(
                      'Unlock to access private creations, folders, and backups.',
                      textAlign: TextAlign.center,
                      style: TextStyle(fontSize: 12.5, color: cs.onSurfaceVariant),
                    ),
                    if (widget.settings.vaultPinSet) ...[
                      const SizedBox(height: 16),
                      TextField(
                        controller: _pinCtrl,
                        keyboardType: TextInputType.number,
                        obscureText: true,
                        decoration: const InputDecoration(labelText: 'Enter PIN', border: OutlineInputBorder()),
                        onSubmitted: (_) => _unlockPin(),
                      ),
                      const SizedBox(height: 10),
                      SizedBox(
                        width: double.infinity,
                        child: FilledButton(onPressed: _unlockPin, child: const Text('Unlock with PIN')),
                      ),
                    ],
                  ],
                ),
              ),
            ),
          ),
        ),
      );
    }

    final folders = <String>{'All Folders', ..._items.where((e) => !e.trashed).map((e) => e.folder)}.toList();
    final activeItems = _items.where((e) => !e.trashed).toList();
    final trashedItems = _items.where((e) => e.trashed).toList();

    final filtered = _items.where((it) {
      if (_filter == 'trash') return it.trashed;
      if (it.trashed) return false;
      if (_folderFilter != 'All Folders' && it.folder != _folderFilter) return false;
      if (_searchQuery.isNotEmpty) {
        if (!it.matchesSearch(_searchQuery)) {
          return false;
        }
      }
      if (_filter == 'photo') return it.type == 'photo';
      if (_filter == 'video') return it.type == 'video' && it.status == 'completed';
      if (_filter == 'gif') return it.type == 'gif';
      if (_filter == 'favorites') return it.favorite;
      if (_filter == 'partial') return it.status == 'partial';
      return true;
    }).toList();

    return Scaffold(
      appBar: AppBar(
        title: Text(_selectMode ? '${_selectedIds.length} Selected' : 'App Gallery'),
        actions: [
          IconButton(
            tooltip: _selectMode ? 'Cancel Selection' : 'Multi-Select',
            icon: Icon(_selectMode ? Icons.close_rounded : Icons.checklist_rounded),
            onPressed: () {
              setState(() {
                _selectMode = !_selectMode;
                if (!_selectMode) _selectedIds.clear();
              });
            },
          ),
          if (_selectMode)
            IconButton(
              tooltip: 'Select All Visible',
              icon: const Icon(Icons.select_all_rounded),
              onPressed: () {
                setState(() {
                  if (_selectedIds.length == filtered.length) {
                    _selectedIds.clear();
                  } else {
                    _selectedIds
                      ..clear()
                      ..addAll(filtered.map((e) => e.id));
                  }
                });
              },
            ),
          Padding(
            padding: const EdgeInsets.only(right: 4),
            child: Center(
              child: Container(
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                decoration: BoxDecoration(
                  color: cs.primary.withValues(alpha: 0.14),
                  borderRadius: BorderRadius.circular(999),
                ),
                child: Text(
                  '${activeItems.length} · ${_fmtBytes(_totalBytes)}',
                  style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700, color: cs.primary),
                ),
              ),
            ),
          ),
          PopupMenuButton<String>(
            icon: const Icon(Icons.more_vert_rounded),
            onSelected: (v) async {
              if (v == 'pdf') {
                // Captured before the await: the context from this build can be gone once
                // the export finishes, and a State.check of `mounted` does not prove the
                // captured context is still in the tree.
                final messenger = ScaffoldMessenger.of(context);
                final res = await EngineBridge.exportVaultPdfLookbook();
                if (mounted && res['ok'] != true) {
                  messenger.showSnackBar(
                    SnackBar(content: Text(res['error']?.toString() ?? 'PDF export failed')),
                  );
                }
              } else if (v == 'tsvault_out') {
                await _promptBackupDialog(isExport: true);
              } else if (v == 'tsvault_in') {
                await _promptBackupDialog(isExport: false);
              } else if (v == 'lock' && widget.settings.vaultPinSet) {
                setState(() => _unlocked = false);
                _syncSecureScreen();
              } else if (v == 'empty_trash') {
                // Permanent and previously unconfirmed — one tap wiped every trashed render.
                final ok = await showDialog<bool>(
                  context: context,
                  builder: (ctx) => AlertDialog(
                    title: Text('Empty Trash (${trashedItems.length})?'),
                    content: const Text(
                        'Every item in the Trash tab will be deleted along with its file. This cannot be undone.'),
                    actions: [
                      TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Cancel')),
                      FilledButton(
                        style: FilledButton.styleFrom(
                            backgroundColor: Theme.of(ctx).colorScheme.error),
                        onPressed: () => Navigator.pop(ctx, true),
                        child: const Text('Empty Trash'),
                      ),
                    ],
                  ),
                );
                if (ok != true) return;
                await EngineBridge.emptyVaultTrash();
                refresh();
              } else if (v == 'clear_all') {
                final ok = await showDialog<bool>(
                  context: context,
                  builder: (ctx) => AlertDialog(
                    title: const Text('Clear App Gallery?'),
                    content: const Text('Deletes all completed & partial renders stored inside TurboSwap.'),
                    actions: [
                      TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Cancel')),
                      FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Clear All')),
                    ],
                  ),
                );
                if (ok == true) {
                  await EngineBridge.clearVault();
                  refresh();
                }
              }
            },
            itemBuilder: (_) => [
              const PopupMenuItem(value: 'pdf', child: ListTile(leading: Icon(Icons.picture_as_pdf_rounded), title: Text('Export PDF Lookbook'))),
              const PopupMenuItem(value: 'tsvault_out', child: ListTile(leading: Icon(Icons.enhanced_encryption_rounded), title: Text('Export Encrypted .tsvault'))),
              const PopupMenuItem(value: 'tsvault_in', child: ListTile(leading: Icon(Icons.restore_page_rounded), title: Text('Restore .tsvault Backup'))),
              if (trashedItems.isNotEmpty)
                PopupMenuItem(value: 'empty_trash', child: ListTile(leading: const Icon(Icons.delete_forever_rounded), title: Text('Empty Trash (${trashedItems.length})'))),
              if (widget.settings.vaultPinSet)
                const PopupMenuItem(value: 'lock', child: ListTile(leading: Icon(Icons.lock_rounded), title: Text('Lock Vault Now'))),
              const PopupMenuItem(value: 'clear_all', child: ListTile(leading: Icon(Icons.delete_sweep_rounded), title: Text('Purge Entire Vault'))),
            ],
          ),
        ],
      ),
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(14, 4, 14, 8),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        controller: _searchCtrl,
                        onChanged: (v) => setState(() => _searchQuery = v),
                        decoration: InputDecoration(
                          hintText: 'Search title, #tags, model, or setting...',
                          prefixIcon: const Icon(Icons.search_rounded, size: 19),
                          suffixIcon: _searchQuery.isNotEmpty
                              ? IconButton(
                                  icon: const Icon(Icons.close_rounded, size: 18),
                                  onPressed: () {
                                    _searchCtrl.clear();
                                    setState(() => _searchQuery = '');
                                  },
                                )
                              : null,
                          isDense: true,
                          contentPadding: const EdgeInsets.symmetric(vertical: 8),
                          border: OutlineInputBorder(borderRadius: BorderRadius.circular(12)),
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    DropdownButton<String>(
                      value: folders.contains(_folderFilter) ? _folderFilter : 'All Folders',
                      underline: const SizedBox.shrink(),
                      items: folders
                          .map((f) => DropdownMenuItem(value: f, child: Text(f, style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600))))
                          .toList(),
                      onChanged: (v) {
                        if (v != null) setState(() => _folderFilter = v);
                      },
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                SingleChildScrollView(
                  scrollDirection: Axis.horizontal,
                  physics: const BouncingScrollPhysics(),
                  child: Row(
                    children: [
                      for (final f in [
                        ('all', 'All (${activeItems.length})'),
                        ('favorites', '★ Favs (${activeItems.where((e) => e.favorite).length})'),
                        ('photo', 'Photos (${activeItems.where((e) => e.type == 'photo').length})'),
                        ('video', 'Videos (${activeItems.where((e) => e.type == 'video' && e.status == 'completed').length})'),
                        ('gif', 'GIFs (${activeItems.where((e) => e.type == 'gif').length})'),
                        ('partial', 'Partial (${activeItems.where((e) => e.status == 'partial').length})'),
                        ('trash', 'Trash (${trashedItems.length})'),
                      ])
                        Padding(
                          padding: const EdgeInsets.only(right: 8),
                          child: ChoiceChip(
                            label: Text(f.$2),
                            selected: _filter == f.$1,
                            onSelected: (_) => setState(() => _filter = f.$1),
                          ),
                        ),
                    ],
                  ),
                ),
              ],
            ),
          ),
          Expanded(
            child: _loading
                ? const Center(child: CircularProgressIndicator())
                : filtered.isEmpty
                    ? Center(
                        child: Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Icon(Icons.collections_outlined, size: 46, color: cs.onSurfaceVariant.withValues(alpha: 0.6)),
                            const SizedBox(height: 10),
                            const Text('No saved projects here yet', style: TextStyle(fontSize: 15, fontWeight: FontWeight.w800)),
                            const SizedBox(height: 4),
                            Text(
                              'Completed swaps, GIFs, and partial cancelled videos appear privately here.',
                              style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
                            ),
                          ],
                        ),
                      )
                    : RefreshIndicator(
                        onRefresh: refresh,
                        child: GridView.builder(
                          padding: const EdgeInsets.fromLTRB(14, 4, 14, 28),
                          physics: const BouncingScrollPhysics(parent: AlwaysScrollableScrollPhysics()),
                          gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
                            crossAxisCount: 2,
                            crossAxisSpacing: 10,
                            mainAxisSpacing: 10,
                            childAspectRatio: 0.68,
                          ),
                          itemCount: filtered.length,
                          itemBuilder: (context, idx) {
                            final it = filtered[idx];
                            final hasThumb = it.thumbPath.isNotEmpty && File(it.thumbPath).existsSync();
                            final isPartial = it.status == 'partial';
                            final isVideo = it.type == 'video';
                            final isGif = it.type == 'gif';
                            final isSelected = _selectedIds.contains(it.id);
                            return RepaintBoundary(
                              child: Card(
                                clipBehavior: Clip.antiAlias,
                                shape: isSelected
                                    ? RoundedRectangleBorder(
                                        borderRadius: BorderRadius.circular(14),
                                        side: BorderSide(color: cs.primary, width: 2.5),
                                      )
                                    : null,
                                child: InkWell(
                                  onTap: () => _openItem(it),
                                  onLongPress: () => _showItemDetailsMenu(it),
                                  child: Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    children: [
                                      Expanded(
                                        child: Stack(
                                          fit: StackFit.expand,
                                          children: [
                                            if (hasThumb)
                                              Image.file(
                                                File(it.thumbPath),
                                                key: ValueKey('vault_${it.id}'),
                                                gaplessPlayback: true,
                                                fit: BoxFit.cover,
                                              )
                                            else
                                              Container(
                                                color: cs.surfaceContainerHighest,
                                                child: Icon(
                                                  isVideo ? Icons.movie_rounded : Icons.image_rounded,
                                                  size: 36,
                                                  color: cs.primary,
                                                ),
                                              ),
                                            if (isVideo)
                                              Center(
                                                child: Container(
                                                  padding: const EdgeInsets.all(8),
                                                  decoration: BoxDecoration(
                                                    color: Colors.black.withValues(alpha: 0.55),
                                                    shape: BoxShape.circle,
                                                  ),
                                                  child: const Icon(Icons.play_arrow_rounded, color: Colors.white, size: 26),
                                                ),
                                              ),
                                            Positioned(
                                              top: 6,
                                              left: 6,
                                              child: Container(
                                                padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 3),
                                                decoration: BoxDecoration(
                                                  color: isPartial
                                                      ? Colors.amber.shade800.withValues(alpha: 0.9)
                                                      : (isVideo || isGif ? cs.primary.withValues(alpha: 0.9) : Colors.black.withValues(alpha: 0.68)),
                                                  borderRadius: BorderRadius.circular(999),
                                                ),
                                                child: Text(
                                                  isPartial ? 'PARTIAL' : (isGif ? 'GIF' : (isVideo ? 'VIDEO' : 'PHOTO')),
                                                  style: TextStyle(
                                                    fontSize: 9.8,
                                                    fontWeight: FontWeight.w800,
                                                    color: (isVideo || isGif) && !isPartial ? cs.onPrimary : Colors.white,
                                                  ),
                                                ),
                                              ),
                                            ),
                                            Positioned(
                                              top: 2,
                                              right: 2,
                                              child: IconButton(
                                                visualDensity: VisualDensity.compact,
                                                icon: Icon(
                                                  it.favorite ? Icons.star_rounded : Icons.star_border_rounded,
                                                  color: it.favorite ? Colors.amber : Colors.white,
                                                  size: 20,
                                                ),
                                                onPressed: () async {
                                                  await EngineBridge.setVaultFavorite(it.id, !it.favorite);
                                                  refresh();
                                                },
                                              ),
                                            ),
                                          ],
                                        ),
                                      ),
                                      Padding(
                                        padding: const EdgeInsets.fromLTRB(9, 7, 9, 2),
                                        child: Column(
                                          crossAxisAlignment: CrossAxisAlignment.start,
                                          children: [
                                            Text(
                                              it.title,
                                              maxLines: 1,
                                              overflow: TextOverflow.ellipsis,
                                              style: const TextStyle(fontSize: 12.2, fontWeight: FontWeight.w800),
                                            ),
                                            Text(
                                              '${it.folder} · ${_fmtTime(it.createdAtMs)} · ${_fmtBytes(it.sizeBytes)}',
                                              maxLines: 1,
                                              overflow: TextOverflow.ellipsis,
                                              style: TextStyle(fontSize: 10.2, color: cs.onSurfaceVariant),
                                            ),
                                          ],
                                        ),
                                      ),
                                      Padding(
                                        padding: const EdgeInsets.symmetric(horizontal: 2),
                                        child: Row(
                                          mainAxisAlignment: MainAxisAlignment.spaceEvenly,
                                          children: [
                                            if (it.trashed) ...[
                                              IconButton(
                                                tooltip: 'Restore',
                                                visualDensity: VisualDensity.compact,
                                                padding: EdgeInsets.zero,
                                                constraints: const BoxConstraints(minWidth: 32, minHeight: 32),
                                                icon: const Icon(Icons.restore_from_trash_rounded, size: 18),
                                                onPressed: () async {
                                                  await EngineBridge.setVaultTrashed(it.id, false);
                                                  refresh();
                                                },
                                              ),
                                              IconButton(
                                                tooltip: 'Delete…',
                                                visualDensity: VisualDensity.compact,
                                                padding: EdgeInsets.zero,
                                                constraints: const BoxConstraints(minWidth: 32, minHeight: 32),
                                                icon: Icon(Icons.delete_outline_rounded, size: 18, color: cs.error),
                                                // Inside Trash, "delete" can only mean one
                                                // thing, so it asks that one thing. The old
                                                // version opened the Trash-or-permanently sheet
                                                // on an item that was already in the Trash,
                                                // which is where the two-step feeling came from.
                                                onPressed: () async {
                                                  final ok = await _confirmPermanentDelete(
                                                      [it.title]);
                                                  if (!ok) return;
                                                  await EngineBridge.deleteVaultItem(it.id);
                                                  refresh();
                                                },
                                              ),
                                            ] else ...[
                                              IconButton(
                                                tooltip: 'Generation Details / Recipe',
                                                visualDensity: VisualDensity.compact,
                                                padding: EdgeInsets.zero,
                                                constraints: const BoxConstraints(minWidth: 28, minHeight: 32),
                                                icon: const Icon(Icons.info_outline_rounded, size: 17),
                                                onPressed: () => _openItemDetails(it),
                                              ),
                                              IconButton(
                                                tooltip: 'Export to Android Gallery',
                                                visualDensity: VisualDensity.compact,
                                                padding: EdgeInsets.zero,
                                                constraints: const BoxConstraints(minWidth: 28, minHeight: 32),
                                                icon: const Icon(Icons.save_alt_rounded, size: 17),
                                                onPressed: () => _exportItem(it),
                                              ),
                                              IconButton(
                                                tooltip: 'Share',
                                                visualDensity: VisualDensity.compact,
                                                padding: EdgeInsets.zero,
                                                constraints: const BoxConstraints(minWidth: 28, minHeight: 32),
                                                icon: const Icon(Icons.share_rounded, size: 17),
                                                onPressed: () => EngineBridge.shareVaultItem(it.id),
                                              ),
                                              if (it.type == 'photo')
                                                IconButton(
                                                  tooltip: 'Send to Studio',
                                                  visualDensity: VisualDensity.compact,
                                                  padding: EdgeInsets.zero,
                                                  constraints: const BoxConstraints(minWidth: 28, minHeight: 32),
                                                  icon: const Icon(Icons.auto_fix_high_rounded, size: 17),
                                                  onPressed: () async {
                                                    final snap = await EngineBridge.sendVaultPhotoToStudio(it.id);
                                                    if (snap != null) {
                                                      widget.onSendPhotoToStudio(snap);
                                                      widget.onJumpToStudio();
                                                    }
                                                  },
                                                ),
                                              if (it.type == 'video')
                                                IconButton(
                                                  tooltip: 'Edit in Video Studio',
                                                  visualDensity: VisualDensity.compact,
                                                  padding: EdgeInsets.zero,
                                                  constraints: const BoxConstraints(minWidth: 28, minHeight: 32),
                                                  icon: const Icon(Icons.movie_edit, size: 17),
                                                  onPressed: () async {
                                                    final res = await EngineBridge.sendVaultVideoToEditor(it.id);
                                                    if (res['ok'] == true) {
                                                      widget.onSendVideoToEditor?.call();
                                                    }
                                                  },
                                                ),
                                              IconButton(
                                                tooltip: 'Delete…',
                                                visualDensity: VisualDensity.compact,
                                                padding: EdgeInsets.zero,
                                                constraints: const BoxConstraints(minWidth: 28, minHeight: 32),
                                                icon: Icon(Icons.delete_outline_rounded, size: 17, color: cs.error),
                                                onPressed: () async =>
                                                    _applyDelete(it.id, await _askDeleteAction(it.title)),
                                              ),
                                            ],
                                          ],
                                        ),
                                      ),
                                    ],
                                  ),
                                ),
                              ),
                            );
                          },
                        ),
                      ),
          ),
          if (_selectMode && _selectedIds.isNotEmpty)
            Container(
              padding: const EdgeInsets.fromLTRB(12, 8, 12, 10),
              decoration: BoxDecoration(
                color: cs.surfaceContainerHigh,
                border: Border(top: BorderSide(color: cs.outlineVariant.withValues(alpha: 0.4))),
              ),
              child: Row(
                children: [
                  if (_selectedIds.length == 2) ...[
                    Expanded(
                      child: FilledButton.icon(
                        onPressed: _openAbCompare,
                        icon: const Icon(Icons.compare_rounded, size: 17),
                        label: const Text('A/B'),
                      ),
                    ),
                    const SizedBox(width: 8),
                  ],
                  Expanded(
                    child: FilledButton.tonalIcon(
                      onPressed: _batchExportSelected,
                      icon: const Icon(Icons.save_alt_rounded, size: 17),
                      label: const Text('Export'),
                    ),
                  ),
                  const SizedBox(width: 8),
                  Expanded(
                    child: FilledButton.icon(
                      onPressed: _batchShareZipSelected,
                      icon: const Icon(Icons.folder_zip_rounded, size: 17),
                      label: const Text('ZIP'),
                    ),
                  ),
                  const SizedBox(width: 8),
                  IconButton.filledTonal(
                    tooltip: 'Delete Selected…',
                    onPressed: _batchDeleteSelected,
                    icon: Icon(Icons.delete_outline_rounded, color: cs.error),
                  ),
                ],
              ),
            ),
        ],
      ),
    );
  }
}
