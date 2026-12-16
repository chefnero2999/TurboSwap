import 'package:material_ui/material_ui.dart';

import '../services/engine_bridge.dart';
import '../widgets/drift_card.dart';

/// Experimental surface. Nothing here is on the main path on purpose.
///
/// The rule for this tab: a tool only graduates to a real tab once it has a test and has been
/// used on a device for a while. Until then it lives here, clearly labelled, so a half-finished
/// idea can never make Studio or Video look broken.
///
/// Everything in this first version is deliberately *safe* — diagnostics and housekeeping that
/// cannot corrupt a render. Bigger experiments (segmentation, erase, prompt edits) need their
/// own scoping pass before they get a card here.
class LabScreen extends StatefulWidget {
  final AppSettingsModel settings;
  final Future<void> Function(Map<String, dynamic>) onUpdateSettings;
  final Future<void> Function() onRefreshModels;

  const LabScreen({
    super.key,
    required this.settings,
    required this.onUpdateSettings,
    required this.onRefreshModels,
  });

  @override
  State<LabScreen> createState() => _LabScreenState();
}

class _LabScreenState extends State<LabScreen> {
  String? _busy;
  final List<String> _log = [];
  List<Map<String, dynamic>> _history = const [];
  static const String _buildLabel = 'Experimental';

  @override
  void initState() {
    super.initState();
    _loadHistory();
  }

  Future<void> _loadHistory() async {
    try {
      final rows = await EngineBridge.benchmarkLog();
      if (mounted) setState(() => _history = rows);
    } catch (_) {
      // A missing or unreadable log is not an error worth showing; the card already says
      // when there is nothing stored.
    }
  }

  /// Fastest recorded median for a tier across all runs. Median, not mean: the first call
  /// after a session rebuild carries one-off setup and an average lets it dominate.
  double? _bestMedian(String tier) {
    double? best;
    for (final r in _history) {
      if (r['tier']?.toString() != tier) continue;
      if (r['ok'] != true) continue;
      final ms = (r['medianMs'] as num?)?.toDouble();
      if (ms == null || ms <= 0) continue;
      if (best == null || ms < best) best = ms;
    }
    return best;
  }

  /// The most recent run's median for a tier, and the run before it, so the card can state a
  /// direction rather than just a number.
  ({double? now, double? before}) _trend(String tier) {
    final hits = _history.where((r) =>
        r['tier']?.toString() == tier && r['ok'] == true).toList();
    double? at(int i) => i < hits.length
        ? (hits[i]['medianMs'] as num?)?.toDouble()
        : null;
    return (now: at(0), before: at(1));
  }

  List<Widget> _buildHistoryRows(ColorScheme cs) {
    const tiers = ['neon', 'xnnpack', 'nnapi'];
    const labels = {
      'neon': 'CPU',
      'xnnpack': 'XNNPACK',
      'nnapi': 'NNAPI',
    };
    final rows = <Widget>[];
    for (final tier in tiers) {
      final t = _trend(tier);
      final best = _bestMedian(tier);
      rows.add(Padding(
        padding: const EdgeInsets.symmetric(vertical: 3),
        child: Row(
          children: [
            SizedBox(
              width: 78,
              child: Text(
                labels[tier]!,
                style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600),
              ),
            ),
            Expanded(
              child: Text(
                t.now == null
                    ? 'no successful run'
                    : '${t.now!.toStringAsFixed(0)} ms'
                        '${best != null && best < t.now! - 1 ? '  ·  best ${best.toStringAsFixed(0)}' : ''}',
                style: TextStyle(
                  fontSize: 12.5,
                  color: t.now == null ? cs.error : null,
                ),
              ),
            ),
            if (t.now != null && t.before != null)
              Text(
                () {
                  final d = t.now! - t.before!;
                  final pct = t.before! == 0 ? 0.0 : d / t.before! * 100;
                  if (pct.abs() < 3) return 'same';
                  return '${pct > 0 ? '+' : ''}${pct.toStringAsFixed(0)}% vs last';
                }(),
                style: TextStyle(
                  fontSize: 11,
                  fontWeight: FontWeight.w700,
                  color: (t.now! - t.before!).abs() / (t.before == 0 ? 1 : t.before!) < 0.03
                      ? cs.onSurfaceVariant
                      : (t.now! < t.before! ? cs.primary : cs.error),
                ),
              ),
          ],
        ),
      ));
    }
    final newest = _history.isNotEmpty ? _history.first : null;
    if (newest != null) {
      rows.add(const SizedBox(height: 8));
      rows.add(Text(
        '${_history.length} run${_history.length == 1 ? '' : 's'} stored · '
        'last ${newest['iso'] ?? '?'} · v${newest['versionName'] ?? '?'}',
        style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
      ));
      final stages = newest['stages'];
      if (stages is Map) {
        final swap = (stages['swapTotal'] as num?)?.toDouble();
        final run = (stages['run'] as num?)?.toDouble();
        final warp = (stages['warp'] as num?)?.toDouble();
        final mask = (stages['mask'] as num?)?.toDouble();
        if (swap != null && run != null) {
          rows.add(const SizedBox(height: 6));
          rows.add(Text(
            'Where the swap time goes: warp ${warp?.toStringAsFixed(0) ?? '?'} ms · '
            'swapper run ${run.toStringAsFixed(0)} ms · '
            'mask ${mask?.toStringAsFixed(0) ?? '?'} ms · '
            'total ${swap.toStringAsFixed(0)} ms',
            style: TextStyle(fontSize: 11, color: cs.onSurfaceVariant),
          ));
          if (swap > 0 && run / swap < 0.5) {
            rows.add(Text(
              'Most of the time is outside the swapper inference — the model is not the '
              'bottleneck.',
              style: TextStyle(fontSize: 11, fontWeight: FontWeight.w600, color: cs.primary),
            ));
          }
        }
      }
      final gpu = newest['gpuProfile']?.toString();
      if (gpu != null && gpu.isNotEmpty) {
        rows.add(Text(
          gpu.toLowerCase().contains('fallback')
              ? 'GPU path: not initialised — $gpu'
              : 'GPU path: $gpu',
          style: TextStyle(
            fontSize: 11,
            color: gpu.toLowerCase().contains('fallback') ? cs.error : cs.onSurfaceVariant,
          ),
        ));
      }
      rows.add(Align(
        alignment: Alignment.centerRight,
        child: TextButton.icon(
          onPressed: () async {
            await EngineBridge.clearBenchmarkLog();
            await _loadHistory();
            _note('Provider log cleared.');
          },
          icon: const Icon(Icons.delete_outline_rounded, size: 16),
          label: const Text('Clear history'),
        ),
      ));
    }
    return rows;
  }

  void _note(String line) {
    if (!mounted) return;
    setState(() {
      _log.insert(0, '${TimeOfDay.now().format(context)}  $line');
      if (_log.length > 40) _log.removeLast();
    });
  }

  Future<void> _run(String label, Future<String> Function() action) async {
    if (_busy != null) return;
    setState(() => _busy = label);
    try {
      _note(await action());
    } catch (e) {
      _note('$label failed: $e');
    } finally {
      if (mounted) setState(() => _busy = null);
    }
  }



  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Scaffold(
      appBar: AppBar(
        title: const Text('Lab'),
        actions: [
          Padding(
            padding: const EdgeInsets.only(right: 10),
            child: Chip(
              visualDensity: VisualDensity.compact,
              // The build number is shown here because three bugs in a row were diagnosed
              // from a screenshot without knowing which build produced it, and one report
              // turned out to be the previous build rather than the current one.
              label: const Text(_buildLabel),
              backgroundColor: cs.tertiaryContainer,
            ),
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(14, 4, 14, 28),
        children: [
          Card(
            color: cs.tertiaryContainer.withValues(alpha: 0.5),
            child: const Padding(
              padding: EdgeInsets.all(14),
              child: Text(
                'Nothing here runs on its own. Nothing here touches a render that is '
                'already going.',
                style: TextStyle(fontSize: 12.5),
              ),
            ),
          ),
          const SizedBox(height: 12),

          _section('Diagnostics', cs),
          _tool(
            cs,
            icon: Icons.speed_rounded,
            title: 'Provider self-test',
            body:
                'Times one tiny swap on each backend: CPU, XNNPACK, NNAPI. Shows which '
                'ones really work on this phone.',
            action: () => _run('Self-test', () async {
              final r = await EngineBridge.runSelfTest();
              // Refresh as soon as the run is stored, so the comparison card reflects it
              // without the user having to know to reload.
              await _loadHistory();
              return r['summary']?.toString() ?? 'Self-test finished without a summary.';
            }),
            label: 'Run self-test',
          ),
          _section('Comparisons', cs),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(Icons.history_rounded,
                          size: 18, color: cs.primary),
                      const SizedBox(width: 8),
                      const Expanded(
                        child: Text(
                          'Provider log',
                          style: TextStyle(
                              fontWeight: FontWeight.w700, fontSize: 14),
                        ),
                      ),
                      IconButton(
                        tooltip: 'Reload',
                        icon: const Icon(Icons.refresh_rounded, size: 18),
                        onPressed: _loadHistory,
                      ),
                    ],
                  ),
                  const Text(
                    'Every self-test is stored, so a new build can be compared with the '
                    'one before. Lower is faster.',
                    style: TextStyle(fontSize: 12),
                  ),
                  const SizedBox(height: 10),
                  if (_history.isEmpty)
                    Text(
                      'No runs yet. Press "Run self-test" above. Results are kept.',
                      style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant),
                    )
                  else
                    ..._buildHistoryRows(cs),
                ],
              ),
            ),
          ),


          // Probe and trace are two answers to the same question ("what is this backend
          // actually doing?"), so they live under one heading instead of looking like two
          // unrelated experiments. The log at the bottom of this tab is their output.
          _section('Settings that do nothing', cs),
          const Card(
            child: Padding(
              padding: EdgeInsets.all(14),
              // Moved here from Settings -> Diagnostics on request: a page that lists the
              // app's own dead switches is an honest developer tool and a bad advert.
              child: const DriftCard(),
            ),
          ),

          _section('Provider diagnostics', cs),

          _tool(
            cs,
            icon: Icons.account_tree_rounded,
            title: 'Probe',
            body: 'Opens a session on each backend and prints what it said. Shows the '
                'difference between a backend that refused and one that ran nothing. '
                'Output appears in the log below.',
            action: () => _run('Provider probe', () async {
              final rows = await EngineBridge.probeProviders();
              if (rows.isEmpty) return 'Probe returned nothing.';
              final parts = rows.map((r) {
                final t = r['tier']?.toString() ?? '?';
                if (r['ok'] == true) {
                  return '$t: opened in '
                      '${(r['openMs'] as num?)?.toStringAsFixed(0) ?? '?'} ms';
                }
                final err = r['error']?.toString() ?? 'no reason given';
                return '$t: FAILED — $err';
              });
              return parts.join(' · ');
            }),
            label: 'Probe providers',
          ),

          _tool(
            cs,
            icon: Icons.timeline_rounded,
            title: 'Node trace',
            body:
                'Runs one swap per backend with profiling on. Shows which backend ran how '
                'many nodes, and the slowest step. Takes a while: it rebuilds every '
                'session three times.',
            action: () => _run('Node trace', () async {
              final rows = await EngineBridge.profileProviders();
              if (rows.isEmpty) return 'Trace returned nothing.';
              final parts = rows.map((r) {
                final t = r['tier']?.toString() ?? '?';
                if (r['ok'] == true) {
                  final split = r['modelSplit']?.toString();
                  final head = '$t: ${r['summary'] ?? 'no summary'}';
                  // The split answers "which model was slow", which the provider line cannot.
                  return (split == null || split.isEmpty) ? head : '$head\n  which model: $split';
                }
                return '$t: NOT ATTRIBUTED — ${r['summary'] ?? 'no trace'}';
              });
              return parts.join('\n\n');
            }),
            label: 'Trace providers',
          ),

          // Housekeeping moved to Settings -> Storage & Setup. An empty section heading with
          // nothing under it is worse than no heading, so it goes with the tools.
          if (_log.isNotEmpty) ...[
            _section('Lab log', cs),
            Card(
              child: Padding(
                padding: const EdgeInsets.all(12),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    for (final line in _log)
                      Padding(
                        padding: const EdgeInsets.symmetric(vertical: 2),
                        child: Text(line, style: const TextStyle(fontSize: 11.5)),
                      ),
                    Align(
                      alignment: Alignment.centerRight,
                      child: TextButton(
                        onPressed: () => setState(_log.clear),
                        child: const Text('Clear log'),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ],

          _section('Planned, not built', cs),
          const Card(
            child: Padding(
              padding: EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(
                    'Ideas only. Not built yet.',
                    style: TextStyle(fontSize: 12),
                  ),
                  SizedBox(height: 10),
                  // Deliberately NOT listed: body/clothing segmentation and object
                  // erase/inpaint. Both were considered and dropped. The existing maskers
                  // segment the face for occlusion safety; repurposing segmentation past the
                  // face is the same capability as nudity generation, and a roadmap card is
                  // how a feature gets built by accident. They stay out.
                  // Removed in 1.1.0.30c. This line told the owner that the mask inspector
                  // and identity blender were "in the Video and V2 tabs, behind the flask
                  // icon". Both were deleted from every tab builds ago, so the page was
                  // directing the reader to a control that does not exist. A roadmap may list
                  // what is not built; it must not claim where it lives.
                  SizedBox(height: 10),
                  _Planned('Frame-accurate mouth pass',
                      'Not possible yet. Swappers only take a whole face, so one region '
                      'cannot be redone on its own.'),
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }


  Widget _section(String title, ColorScheme cs) => Padding(
        padding: const EdgeInsets.fromLTRB(4, 18, 4, 8),
        child: Text(
          title.toUpperCase(),
          style: TextStyle(
            fontSize: 11,
            letterSpacing: 0.8,
            fontWeight: FontWeight.w800,
            color: cs.primary,
          ),
        ),
      );

  Widget _tool(
    ColorScheme cs, {
    required IconData icon,
    required String title,
    required String body,
    required Future<void> Function() action,
    required String label,
  }) {
    final running = _busy == title;
    return Card(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(14, 12, 14, 10),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Icon(icon, size: 20, color: cs.primary),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(title,
                      style: const TextStyle(
                          fontSize: 14, fontWeight: FontWeight.w800)),
                ),
              ],
            ),
            const SizedBox(height: 6),
            Text(body,
                style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant)),
            const SizedBox(height: 8),
            Align(
              alignment: Alignment.centerRight,
              child: FilledButton.tonal(
                onPressed: _busy == null ? action : null,
                child: Text(running ? 'Working…' : label),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _Planned extends StatelessWidget {
  final String title;
  final String detail;
  const _Planned(this.title, this.detail);

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(title,
              style:
                  const TextStyle(fontSize: 13, fontWeight: FontWeight.w700)),
          Text(detail,
              style: TextStyle(fontSize: 11.5, color: cs.onSurfaceVariant)),
        ],
      ),
    );
  }
}
