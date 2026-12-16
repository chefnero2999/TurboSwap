import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

/// What is actually using space, by category.
///
/// The section this sits in was called "Storage & Setup" and contained a cache clear, a
/// wipe-everything button and the onboarding guide — no storage figures at all. This is the
/// thing the name promised.
///
/// It reports and does not delete. Every destructive action already has a home elsewhere on
/// the screen with its own confirmation; a report that is also a control panel is how you lose
/// a library to a mis-tap.
class StorageReportCard extends StatefulWidget {
  const StorageReportCard({super.key});

  @override
  State<StorageReportCard> createState() => _StorageReportCardState();
}

class _StorageReportCardState extends State<StorageReportCard> {
  Map<String, dynamic>? _data;
  bool _loading = true;

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      final r = await const MethodChannel('com.neroturbo.swap/engine')
          .invokeMapMethod<dynamic, dynamic>('storageOverview');
      if (!mounted) return;
      setState(() {
        _data = r == null ? null : Map<String, dynamic>.from(r);
        _loading = false;
      });
    } catch (_) {
      if (mounted) setState(() => _loading = false);
    }
  }

  static String _fmt(int bytes) {
    if (bytes <= 0) return '0 MB';
    final mb = bytes / (1024 * 1024);
    if (mb >= 1024) return '${(mb / 1024).toStringAsFixed(2)} GB';
    return '${mb.toStringAsFixed(1)} MB';
  }

  static int _int(dynamic v) => v is num ? v.toInt() : 0;

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final d = _data;

    final rows = <(String, int, String)>[
      ('App Gallery', _int(d?['galleryBytes']), 'Photos, videos and partial clips you saved'),
      ('Models', _int(d?['modelBytes']) + _int(d?['v2ModelBytes']), 'Downloaded engines. Re-downloadable'),
      ('Preview cache', _int(d?['cacheBytes']), 'Temporary. Safe to clear'),
      ('Render log', _int(d?['logsBytes']), 'Recent history for bug reports'),
    ];
    final appTotal = rows.fold<int>(0, (a, r) => a + r.$2);
    final free = _int(d?['freeBytes']);
    final total = _int(d?['totalBytes']);

    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 4, 16, 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(Icons.pie_chart_outline_rounded, size: 18, color: cs.primary),
              const SizedBox(width: 8),
              const Expanded(
                child: Text(
                  'What is using space',
                  style: TextStyle(fontSize: 13.5, fontWeight: FontWeight.w700),
                ),
              ),
              IconButton(
                tooltip: 'Refresh',
                visualDensity: VisualDensity.compact,
                icon: const Icon(Icons.refresh_rounded, size: 18),
                onPressed: () {
                  setState(() => _loading = true);
                  _load();
                },
              ),
            ],
          ),
          if (_loading)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 8),
              child: Text('Measuring…',
                  style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant)),
            )
          else if (d == null)
            Padding(
              padding: const EdgeInsets.symmetric(vertical: 8),
              child: Text('Could not read storage figures.',
                  style: TextStyle(fontSize: 12, color: cs.error)),
            )
          else ...[
            for (final r in rows)
              Padding(
                padding: const EdgeInsets.only(bottom: 7),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(r.$1,
                              style: const TextStyle(
                                  fontSize: 12.5, fontWeight: FontWeight.w600)),
                          Text(r.$3,
                              style: TextStyle(
                                  fontSize: 11, color: cs.onSurfaceVariant)),
                        ],
                      ),
                    ),
                    const SizedBox(width: 8),
                    Text(_fmt(r.$2),
                        style: const TextStyle(
                            fontSize: 12.5, fontWeight: FontWeight.w700)),
                  ],
                ),
              ),
            const Divider(height: 16),
            Row(
              children: [
                Expanded(
                  child: Text('This app',
                      style: TextStyle(
                          fontSize: 12.5,
                          fontWeight: FontWeight.w700,
                          color: cs.onSurfaceVariant)),
                ),
                Text(_fmt(appTotal),
                    style: const TextStyle(
                        fontSize: 13, fontWeight: FontWeight.w800)),
              ],
            ),
            // Device free space is deliberately last and labelled, because it is the phone's
            // number, not the app's, and confusing the two is how "I have 40 GB free" and
            // "not enough space" end up in the same bug report.
            if (total > 0)
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Text(
                  'Device: ${_fmt(free)} free of ${_fmt(total)}',
                  style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant),
                ),
              ),
          ],
        ],
      ),
    );
  }
}
