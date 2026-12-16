import 'dart:io';
import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';

class AbComparePage extends StatelessWidget {
  final VaultItemModel itemA;
  final VaultItemModel itemB;

  const AbComparePage({
    super.key,
    required this.itemA,
    required this.itemB,
  });

  Map<String, String> _flattenMeta(VaultItemModel item) {
    final out = <String, String>{};
    void walk(String prefix, dynamic node) {
      if (node is Map) {
        node.forEach((k, v) {
          final key = prefix.isEmpty ? k.toString() : '$prefix.$k';
          walk(key, v);
        });
      } else if (node != null) {
        if (node is double) {
          out[prefix] = (node - node.roundToDouble()).abs() < 0.001
              ? node.toStringAsFixed(0)
              : node.toStringAsFixed(2);
        } else if (node is bool) {
          out[prefix] = node ? 'ON' : 'OFF';
        } else {
          out[prefix] = node.toString();
        }
      }
    }

    walk('', item.meta);
    return out;
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final flatA = _flattenMeta(itemA);
    final flatB = _flattenMeta(itemB);
    final allKeys = <String>{...flatA.keys, ...flatB.keys}.toList()..sort();
    final diffs = allKeys.where((k) => flatA[k] != flatB[k] && !k.startsWith('stats.')).toList();
    final statDiffs = allKeys.where((k) => flatA[k] != flatB[k] && k.startsWith('stats.')).toList();

    return Scaffold(
      appBar: AppBar(title: const Text('A/B Result Compare')),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(14, 8, 14, 24),
        children: [
          Row(
            children: [
              Expanded(
                child: Card(
                  clipBehavior: Clip.antiAlias,
                  child: Column(
                    children: [
                      AspectRatio(
                        aspectRatio: 0.8,
                        child: Image.file(File(itemA.filePath), fit: BoxFit.cover),
                      ),
                      Padding(
                        padding: const EdgeInsets.all(8),
                        child: Text(
                          'A · ${itemA.subtitle}',
                          maxLines: 2,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Card(
                  clipBehavior: Clip.antiAlias,
                  child: Column(
                    children: [
                      AspectRatio(
                        aspectRatio: 0.8,
                        child: Image.file(File(itemB.filePath), fit: BoxFit.cover),
                      ),
                      Padding(
                        padding: const EdgeInsets.all(8),
                        child: Text(
                          'B · ${itemB.subtitle}',
                          maxLines: 2,
                          overflow: TextOverflow.ellipsis,
                          style: const TextStyle(fontSize: 11.5, fontWeight: FontWeight.w700),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 12),
          Card(
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(Icons.compare_arrows_rounded, size: 18, color: cs.primary),
                      const SizedBox(width: 8),
                      const Text('Settings Differences', style: TextStyle(fontSize: 14.5, fontWeight: FontWeight.w800)),
                    ],
                  ),
                  const SizedBox(height: 10),
                  if (diffs.isEmpty && statDiffs.isEmpty)
                    Text(
                      'Both items used identical recorded settings (or lack recipe metadata).',
                      style: TextStyle(fontSize: 12.5, color: cs.onSurfaceVariant),
                    )
                  else ...[
                    for (final k in [...diffs, ...statDiffs])
                      Padding(
                        padding: const EdgeInsets.symmetric(vertical: 4),
                        child: Row(
                          children: [
                            Expanded(
                              flex: 3,
                              child: Text(
                                k.replaceFirst('models.', '').replaceFirst('tuning.', '').replaceFirst('toggles.', '').replaceFirst('stats.', ''),
                                style: TextStyle(fontSize: 12, color: cs.onSurfaceVariant, fontWeight: FontWeight.w600),
                              ),
                            ),
                            Expanded(
                              flex: 2,
                              child: Text(
                                flatA[k] ?? '-',
                                textAlign: TextAlign.center,
                                style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: cs.primary),
                              ),
                            ),
                            const Text('vs', style: TextStyle(fontSize: 10.5)),
                            Expanded(
                              flex: 2,
                              child: Text(
                                flatB[k] ?? '-',
                                textAlign: TextAlign.center,
                                style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: cs.secondary),
                              ),
                            ),
                          ],
                        ),
                      ),
                  ],
                ],
              ),
            ),
          ),
        ],
      ),
    );
  }
}
