import 'dart:io';
import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';
import '../widgets/inline_video_player.dart';
import '../widgets/zoom_lightbox.dart';

class GalleryVaultScreen extends StatefulWidget {
  final AppSettingsModel settings;
  final Future<void> Function(Map<String, dynamic> patch) onUpdateSettings;
  final ValueChanged<StudioSnapshot> onSendPhotoToStudio;
  final VoidCallback? onSendVideoToEditor;
  final VoidCallback onJumpToStudio;

  const GalleryVaultScreen({
    super.key,
    required this.settings,
    required this.onUpdateSettings,
    required this.onSendPhotoToStudio,
    this.onSendVideoToEditor,
    required this.onJumpToStudio,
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

  bool get _lockActive =>
      (widget.settings.vaultPinSet || widget.settings.biometricLock) && !_unlocked;

  @override
  void initState() {
    super.initState();
    _unlocked = !(widget.settings.vaultPinSet || widget.settings.biometricLock);
    refresh();
  }

  @override
  void dispose() {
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

  Future<void> _unlockBiometric() async {
    final res = await EngineBridge.authenticateBiometric();
    if (!mounted) return;
    if (res['ok'] == true) {
      setState(() => _unlocked = true);
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text(res['error']?.toString() ?? 'Biometric auth failed')),
      );
    }
  }

  Future<void> _unlockPin() async {
    final ok = await EngineBridge.verifyVaultPin(_pinCtrl.text.trim());
    if (!mounted) return;
    if (ok) {
      _pinCtrl.clear();
      setState(() => _unlocked = true);
    } else {
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Incorrect Vault PIN')),
      );
    }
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
              padding: const EdgeInsets.fromLTRB(16, 16, 16, 20),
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
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Cancel')),
          FilledButton(onPressed: () => Navigator.pop(ctx, 'save'), child: const Text('Save')),
        ],
      ),
    );
    if (action == 'save') {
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
                    if (widget.settings.biometricLock) ...[
                      const SizedBox(height: 10),
                      SizedBox(
                        width: double.infinity,
                        child: FilledButton.tonalIcon(
                          onPressed: _unlockBiometric,
                          icon: const Icon(Icons.fingerprint_rounded),
                          label: const Text('Unlock with Biometric'),
                        ),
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
        final q = _searchQuery.toLowerCase();
        if (!it.title.toLowerCase().contains(q) &&
            !it.tags.toLowerCase().contains(q) &&
            !it.folder.toLowerCase().contains(q)) {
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
                final res = await EngineBridge.exportVaultPdfLookbook();
                if (mounted && res['ok'] != true) {
                  ScaffoldMessenger.of(context).showSnackBar(
                    SnackBar(content: Text(res['error']?.toString() ?? 'PDF export failed')),
                  );
                }
              } else if (v == 'tsvault_out') {
                await _promptBackupDialog(isExport: true);
              } else if (v == 'tsvault_in') {
                await _promptBackupDialog(isExport: false);
              } else if (v == 'lock' && (widget.settings.vaultPinSet || widget.settings.biometricLock)) {
                setState(() => _unlocked = false);
              } else if (v == 'empty_trash') {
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
              if (widget.settings.vaultPinSet || widget.settings.biometricLock)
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
                          hintText: 'Search title, folder, or #tags...',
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
                                      Row(
                                        mainAxisAlignment: MainAxisAlignment.spaceEvenly,
                                        children: [
                                          if (it.trashed) ...[
                                            IconButton(
                                              tooltip: 'Restore',
                                              visualDensity: VisualDensity.compact,
                                              icon: const Icon(Icons.restore_from_trash_rounded, size: 18),
                                              onPressed: () async {
                                                await EngineBridge.setVaultTrashed(it.id, false);
                                                refresh();
                                              },
                                            ),
                                            IconButton(
                                              tooltip: 'Delete Forever',
                                              visualDensity: VisualDensity.compact,
                                              icon: Icon(Icons.delete_forever_rounded, size: 18, color: cs.error),
                                              onPressed: () async {
                                                await EngineBridge.deleteVaultItem(it.id);
                                                refresh();
                                              },
                                            ),
                                          ] else ...[
                                            IconButton(
                                              tooltip: 'Export to Android Gallery',
                                              visualDensity: VisualDensity.compact,
                                              icon: const Icon(Icons.save_alt_rounded, size: 18),
                                              onPressed: () => _exportItem(it),
                                            ),
                                            IconButton(
                                              tooltip: 'Share',
                                              visualDensity: VisualDensity.compact,
                                              icon: const Icon(Icons.share_rounded, size: 18),
                                              onPressed: () => EngineBridge.shareVaultItem(it.id),
                                            ),
                                            if (it.type == 'photo')
                                              IconButton(
                                                tooltip: 'Send to Studio',
                                                visualDensity: VisualDensity.compact,
                                                icon: const Icon(Icons.auto_fix_high_rounded, size: 18),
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
                                                icon: const Icon(Icons.movie_edit, size: 18),
                                                onPressed: () async {
                                                  final res = await EngineBridge.sendVaultVideoToEditor(it.id);
                                                  if (res['ok'] == true) {
                                                    widget.onSendVideoToEditor?.call();
                                                  }
                                                },
                                              ),
                                            IconButton(
                                              tooltip: 'Move to Trash',
                                              visualDensity: VisualDensity.compact,
                                              icon: Icon(Icons.delete_outline_rounded, size: 18, color: cs.error),
                                              onPressed: () async {
                                                await EngineBridge.setVaultTrashed(it.id, true);
                                                refresh();
                                              },
                                            ),
                                          ],
                                        ],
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
                      label: const Text('Share ZIP'),
                    ),
                  ),
                  const SizedBox(width: 8),
                  IconButton.filledTonal(
                    tooltip: 'Move Selected to Trash',
                    onPressed: _batchTrashSelected,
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
