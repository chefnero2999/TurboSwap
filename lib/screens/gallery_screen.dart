import 'dart:io';
import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';
import '../widgets/zoom_lightbox.dart';

class GalleryVaultScreen extends StatefulWidget {
  final ValueChanged<StudioSnapshot> onSendPhotoToStudio;
  final VoidCallback onJumpToStudio;

  const GalleryVaultScreen({
    super.key,
    required this.onSendPhotoToStudio,
    required this.onJumpToStudio,
  });

  @override
  State<GalleryVaultScreen> createState() => GalleryVaultScreenState();
}

class GalleryVaultScreenState extends State<GalleryVaultScreen> {
  List<VaultItemModel> _items = const [];
  int _totalBytes = 0;
  String _filter = 'all'; // 'all' | 'photo' | 'video' | 'partial'
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    refresh();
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
    if (item.type == 'video') {
      final res = await EngineBridge.playVaultVideo(item.id);
      if (!mounted) return;
      if (res['ok'] != true) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text(res['error']?.toString() ?? 'Could not open video player')),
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

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final filtered = _items.where((it) {
      if (_filter == 'photo') return it.type == 'photo';
      if (_filter == 'video') return it.type == 'video' && it.status == 'completed';
      if (_filter == 'partial') return it.status == 'partial';
      return true;
    }).toList();

    return Scaffold(
      appBar: AppBar(
        title: const Text('App Gallery'),
        actions: [
          Padding(
            padding: const EdgeInsets.only(right: 6),
            child: Center(
              child: Container(
                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                decoration: BoxDecoration(
                  color: cs.primary.withValues(alpha: 0.14),
                  borderRadius: BorderRadius.circular(999),
                ),
                child: Text(
                  '${_items.length} · ${_fmtBytes(_totalBytes)}',
                  style: TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700, color: cs.primary),
                ),
              ),
            ),
          ),
          if (_items.isNotEmpty)
            IconButton(
              tooltip: 'Clear Vault',
              onPressed: () async {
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
              },
              icon: const Icon(Icons.delete_sweep_rounded),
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
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                  decoration: BoxDecoration(
                    color: cs.surfaceContainerHigh,
                    borderRadius: BorderRadius.circular(12),
                  ),
                  child: Row(
                    children: [
                      Icon(Icons.lock_outline_rounded, size: 16, color: cs.primary),
                      const SizedBox(width: 8),
                      Expanded(
                        child: Text(
                          'Private app vault — nothing enters Android Gallery unless you tap Export.',
                          style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant, fontWeight: FontWeight.w600),
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 10),
                SingleChildScrollView(
                  scrollDirection: Axis.horizontal,
                  physics: const BouncingScrollPhysics(),
                  child: Row(
                    children: [
                      for (final f in [
                        ('all', 'All (${_items.length})'),
                        ('photo', 'Photos (${_items.where((e) => e.type == 'photo').length})'),
                        ('video', 'Videos (${_items.where((e) => e.type == 'video' && e.status == 'completed').length})'),
                        ('partial', 'Partial (${_items.where((e) => e.status == 'partial').length})'),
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
                              'Completed swaps and partial cancelled videos appear automatically.',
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
                            childAspectRatio: 0.72,
                          ),
                          itemCount: filtered.length,
                          itemBuilder: (context, idx) {
                            final it = filtered[idx];
                            final hasThumb = it.thumbPath.isNotEmpty && File(it.thumbPath).existsSync();
                            final isPartial = it.status == 'partial';
                            final isVideo = it.type == 'video';
                            return RepaintBoundary(
                              child: Card(
                                clipBehavior: Clip.antiAlias,
                                child: InkWell(
                                  onTap: () => _openItem(it),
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
                                                      : (isVideo ? cs.primary.withValues(alpha: 0.9) : Colors.black.withValues(alpha: 0.68)),
                                                  borderRadius: BorderRadius.circular(999),
                                                ),
                                                child: Text(
                                                  isPartial ? 'PARTIAL' : (isVideo ? 'VIDEO' : 'PHOTO'),
                                                  style: TextStyle(
                                                    fontSize: 9.8,
                                                    fontWeight: FontWeight.w800,
                                                    color: isVideo && !isPartial ? cs.onPrimary : Colors.white,
                                                  ),
                                                ),
                                              ),
                                            ),
                                          ],
                                        ),
                                      ),
                                      Padding(
                                        padding: const EdgeInsets.fromLTRB(9, 7, 9, 4),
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
                                              '${_fmtTime(it.createdAtMs)} · ${_fmtBytes(it.sizeBytes)}',
                                              maxLines: 1,
                                              overflow: TextOverflow.ellipsis,
                                              style: TextStyle(fontSize: 10.5, color: cs.onSurfaceVariant),
                                            ),
                                          ],
                                        ),
                                      ),
                                      Row(
                                        mainAxisAlignment: MainAxisAlignment.spaceEvenly,
                                        children: [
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
                                          if (!isVideo)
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
                                          IconButton(
                                            tooltip: 'Delete',
                                            visualDensity: VisualDensity.compact,
                                            icon: Icon(Icons.delete_outline_rounded, size: 18, color: cs.error),
                                            onPressed: () async {
                                              await EngineBridge.deleteVaultItem(it.id);
                                              refresh();
                                            },
                                          ),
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
        ],
      ),
    );
  }
}
