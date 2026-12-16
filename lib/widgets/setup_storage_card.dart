
import 'package:material_ui/material_ui.dart';

import '../services/engine_bridge.dart';

/// Storage report + cache housekeeping, as they appear **inside Settings**.
///
/// Graduated out of Lab. These answer "why is my phone full" and "the app is being weird,
/// can I reset the engine", which are Settings questions, not experiment questions. Keeping
/// them in a tab labelled Experimental meant they were read as unfinished.
class SetupStorageCard extends StatefulWidget {
  const SetupStorageCard({super.key});

  @override
  State<SetupStorageCard> createState() => _SetupStorageCardState();
}

class _SetupStorageCardState extends State<SetupStorageCard> {
  bool _busy = false;
  Map<String, dynamic>? _storage;
  String? _note;

  Future<void> _measure() async {
    if (_busy) return;
    setState(() {
      _busy = true;
      _note = null;
    });
    try {
      final r = await EngineBridge.vaultDiagnostics();
      if (mounted) setState(() => _storage = r);
    } catch (e) {
      if (mounted) setState(() => _note = 'Could not measure storage: $e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _clearOrtCache() async {
    if (_busy) return;
    setState(() => _busy = true);
    try {
      final r = await EngineBridge.clearOrtCache();
      if (!mounted) return;
      setState(() => _note = r['ok'] == true
          ? 'Cache cleared. The next render rebuilds it, so that one is slower.'
          : 'Could not clear the cache.');
    } catch (e) {
      if (mounted) setState(() => _note = 'Could not clear the cache: $e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _reopenSessions() async {
    if (_busy) return;
    setState(() => _busy = true);
    try {
      final r = await EngineBridge.reloadNeuralSessions();
      if (!mounted) return;
      setState(() => _note = r['ok'] == true
          ? 'Neural sessions reopened.'
          : 'Sessions could not be reopened while a render is running.');
    } catch (e) {
      if (mounted) setState(() => _note = 'Could not reopen sessions: $e');
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Column(
      children: [
        ListTile(
          contentPadding: EdgeInsets.zero,
          leading: Icon(Icons.pie_chart_outline_rounded, color: cs.primary),
          title: const Text('Storage report'),
          subtitle: const Text('What the vault, models and caches are using'),
          trailing: TextButton(
            onPressed: _busy ? null : _measure,
            child: Text(_busy ? '…' : 'Measure'),
          ),
        ),
        if (_storage != null) _storageRows(cs),
        const Divider(height: 20),
        ListTile(
          contentPadding: EdgeInsets.zero,
          leading: Icon(Icons.cleaning_services_outlined, color: cs.primary),
          title: const Text('Clear ORT cache'),
          subtitle: const Text(
            'Safe. Frees space and fixes a corrupted cache; the next render is slower once.',
          ),
          trailing: TextButton(
            onPressed: _busy ? null : _clearOrtCache,
            child: const Text('Clear'),
          ),
        ),
        ListTile(
          contentPadding: EdgeInsets.zero,
          leading: Icon(Icons.refresh_rounded, color: cs.primary),
          title: const Text('Reopen neural sessions'),
          subtitle: const Text(
            'Use after changing an accelerator or model. Refused while rendering.',
          ),
          trailing: TextButton(
            onPressed: _busy ? null : _reopenSessions,
            child: const Text('Reopen'),
          ),
        ),
        if (_note != null)
          Padding(
            padding: const EdgeInsets.only(top: 8),
            child: Align(
              alignment: Alignment.centerLeft,
              child: Text(
                _note!,
                style: TextStyle(fontSize: 12, height: 1.4, color: cs.onSurfaceVariant),
              ),
            ),
          ),
      ],
    );
  }

  Widget _storageRows(ColorScheme cs) {
    final s = _storage!;
    // The bridge returns a map of label -> bytes-ish. Render whatever numeric entries exist
    // rather than hardcoding key names, so a field added in Kotlin shows up without a Dart
    // change here.
    final rows = <MapEntry<String, num>>[];
    for (final e in s.entries) {
      final v = e.value;
      if (v is num) rows.add(MapEntry(e.key.toString(), v));
    }
    if (rows.isEmpty) {
      return Padding(
        padding: const EdgeInsets.symmetric(vertical: 6),
        child: Text(
          'No figures came back from the report.',
          style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
        ),
      );
    }
    return Padding(
      padding: const EdgeInsets.only(top: 4),
      child: Wrap(
        spacing: 8,
        runSpacing: 6,
        children: rows.map((e) {
          return Container(
            padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
            decoration: BoxDecoration(
              color: cs.surfaceContainerHighest.withValues(alpha: 0.6),
              borderRadius: BorderRadius.circular(10),
            ),
            child: Text(
              '${_pretty(e.key)}  ${_bytes(e.value)}',
              style: const TextStyle(fontSize: 11.5, height: 1.2),
            ),
          );
        }).toList(),
      ),
    );
  }

  static String _pretty(String key) {
    // camelCase -> Sentence case
    final spaced = key.replaceAllMapped(
      RegExp(r'(?<!^)([A-Z])'),
      (m) => ' ${m.group(1)!.toLowerCase()}',
    );
    return spaced.isEmpty ? key : spaced[0].toUpperCase() + spaced.substring(1);
  }

  static String _bytes(num v) {
    final b = v.toDouble();
    if (b >= 1024 * 1024 * 1024) return '${(b / (1024 * 1024 * 1024)).toStringAsFixed(2)} GB';
    if (b >= 1024 * 1024) return '${(b / (1024 * 1024)).toStringAsFixed(1)} MB';
    if (b >= 1024) return '${(b / 1024).toStringAsFixed(0)} KB';
    return b.toStringAsFixed(0);
  }
}
