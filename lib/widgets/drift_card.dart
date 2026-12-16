import 'package:material_ui/material_ui.dart';

import '../services/engine_bridge.dart';

/// Drift: what changed in your settings, and what your settings are not doing.
///
/// Lives in **Settings -> Diagnostics & Bug Reporting**, and nowhere else. It answers a support
/// question ("why does this render look different from last week"), which is what that section
/// is for.
///
/// This widget used to also contain Preflight, and both of them also rendered inside the Lab
/// tab — so Preflight appeared in three places at once. Preflight now exists only as
/// `PreflightCard` in the Video tab, and the Lab tab shows neither. One tool, one place.
class DriftCard extends StatefulWidget {
  const DriftCard({super.key});

  @override
  State<DriftCard> createState() => _DriftCardState();
}

class _DriftCardState extends State<DriftCard> {
  String? _busy;
  String? _note;
  List<Map<String, dynamic>> _inert = const [];
  Future<void> _guard(String label, Future<void> Function() body) async {
    if (_busy != null) return;
    setState(() {
      _busy = label;
      _note = null;
    });
    try {
      await body();
    } catch (e) {
      if (mounted) setState(() => _note = '$label failed: $e');
    } finally {
      if (mounted) setState(() => _busy = null);
    }
  }

  Future<void> _loadInert() => _guard('inert', () async {
        final rows = await EngineBridge.labDriftInert();
        if (mounted) setState(() => _inert = rows);
      });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Icon(Icons.rule_rounded, size: 18, color: cs.primary),
            const SizedBox(width: 8),
            const Expanded(
              child: Text(
                'Drift',
                style: TextStyle(fontSize: 14, fontWeight: FontWeight.w800),
              ),
            ),
            TextButton(
              onPressed: _busy == null ? _loadInert : null,
              child: Text(_busy == 'inert' ? '…' : 'Inactive settings'),
            ),
          ],
        ),
        Text(
          'Lists settings that do nothing on this build. It changes nothing.',
          style: TextStyle(fontSize: 12, height: 1.4, color: cs.onSurfaceVariant),
        ),
        if (_inert.isNotEmpty) ...[
          const SizedBox(height: 10),
          ..._inert.map((r) => _inertRow(cs, r)),
        ],
        if (_note != null) ...[
          const SizedBox(height: 8),
          Text(
            _note!,
            style: TextStyle(fontSize: 11.5, height: 1.4, color: cs.onSurfaceVariant),
          ),
        ],
      ],
    );
  }

  Widget _inertRow(ColorScheme cs, Map<String, dynamic> r) => Padding(
        padding: const EdgeInsets.only(bottom: 8),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              '${r['key']}  =  ${r['current']}',
              style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700),
            ),
            const SizedBox(height: 2),
            Text(
              r['why']?.toString() ?? '',
              style: TextStyle(fontSize: 11.5, height: 1.4, color: cs.onSurfaceVariant),
            ),
          ],
        ),
      );
}
