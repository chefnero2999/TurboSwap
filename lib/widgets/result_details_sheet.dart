import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

class ResultDetailsSheet extends StatelessWidget {
  final String title;
  final String subtitle;
  final String type; // "photo" | "video" | "gif"
  final Map<String, dynamic> meta;
  final void Function(Map<String, dynamic> meta)? onReuseSettings;
  final void Function(Map<String, dynamic> meta)? onSaveAsPreset;

  const ResultDetailsSheet({
    super.key,
    required this.title,
    required this.subtitle,
    required this.type,
    required this.meta,
    this.onReuseSettings,
    this.onSaveAsPreset,
  });

  static Future<void> show(
    BuildContext context, {
    required String title,
    required String subtitle,
    required String type,
    required Map<String, dynamic> meta,
    void Function(Map<String, dynamic> meta)? onReuseSettings,
    void Function(Map<String, dynamic> meta)? onSaveAsPreset,
  }) {
    return showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      builder: (_) => ResultDetailsSheet(
        title: title,
        subtitle: subtitle,
        type: type,
        meta: meta,
        onReuseSettings: onReuseSettings,
        onSaveAsPreset: onSaveAsPreset,
      ),
    );
  }

  Map<String, dynamic> _sub(String key) {
    final v = meta[key];
    if (v is Map<String, dynamic>) return v;
    if (v is Map) return v.map((k, val) => MapEntry(k.toString(), val));
    return const {};
  }

  String _fmtVal(dynamic v) {
    if (v == null) return '-';
    if (v is bool) return v ? 'ON' : 'OFF';
    if (v is double) {
      return (v - v.roundToDouble()).abs() < 0.001
          ? v.toStringAsFixed(0)
          : v.toStringAsFixed(2);
    }
    return v.toString();
  }

  String _prettyModel(String id) {
    return switch (id) {
      'hififace' => 'HiFiFace-256',
      'hyperswap_1a' => 'HyperSwap 1A-256',
      'simswap_256' => 'SimSwap 256',
      'xseg_1' => 'XSeg-1 Occlusion',
      'bisenet_r34' => 'BiSeNet ResNet34',
      'bisenet' => 'BiSeNet ResNet18',
      'gfpgan_14' => 'GFPGAN v1.4',
      'gpen_512' => 'GPEN-BFR-512',
      'gpen' => 'GPEN-BFR-256',
      'span_x4' => 'SPAN 4× Upscaler',
      'arcface' => 'ArcFace R50',
      'geometric_3d' => 'Geometric 3D Fallback',
      'enhance_only' => 'Enhance-Only',
      'cross_swap_1_2' => 'Auto Cross-Swap',
      '' || 'none' => 'None',
      _ => id,
    };
  }

  String _buildPlainText() {
    final sb = StringBuffer();
    sb.writeln('$title ($type)');
    if (subtitle.isNotEmpty) sb.writeln(subtitle);
    void writeSec(String name, Map<String, dynamic> m) {
      if (m.isEmpty) return;
      sb.writeln('\n[$name]');
      m.forEach((k, v) {
        if (v != null && v.toString().isNotEmpty) {
          sb.writeln('  $k: ${_fmtVal(v)}');
        }
      });
    }

    writeSec('Models', _sub('models'));
    writeSec('Tuning', _sub('tuning'));
    writeSec('Toggles', _sub('toggles'));
    writeSec('Video Settings', _sub('videoSettings'));
    writeSec('Audio', _sub('audio'));
    writeSec('Source Info', _sub('sourceInfo'));
    writeSec('Stats', _sub('stats'));
    writeSec('V2 Render Report', _sub('v2Report'));
    return sb.toString().trim();
  }

  Widget _kvChips(ColorScheme cs, Map<String, String> entries) {
    return Wrap(
      spacing: 8,
      runSpacing: 8,
      children: entries.entries.map((e) {
        return Container(
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
          decoration: BoxDecoration(
            color: cs.surfaceContainerHigh,
            borderRadius: BorderRadius.circular(10),
            border: Border.all(color: cs.outlineVariant.withValues(alpha: 0.35)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                e.key,
                style: TextStyle(fontSize: 10.2, color: cs.onSurfaceVariant, fontWeight: FontWeight.w600),
              ),
              const SizedBox(height: 1),
              Text(
                e.value,
                style: const TextStyle(fontSize: 12.2, fontWeight: FontWeight.w800),
              ),
            ],
          ),
        );
      }).toList(),
    );
  }

  Widget _section(ColorScheme cs, IconData icon, String heading, Map<String, String> entries) {
    if (entries.isEmpty) return const SizedBox.shrink();
    return Padding(
      padding: const EdgeInsets.only(bottom: 14),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(icon, size: 16, color: cs.primary),
              const SizedBox(width: 6),
              Text(heading, style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w800)),
            ],
          ),
          const SizedBox(height: 8),
          _kvChips(cs, entries),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final models = _sub('models');
    final tuning = _sub('tuning');
    final toggles = _sub('toggles');
    final vid = _sub('videoSettings');
    final audio = _sub('audio');
    final src = _sub('sourceInfo');
    final stats = _sub('stats');
    final v2Report = _sub('v2Report');

    final modelEntries = <String, String>{};
    if (models.isNotEmpty) {
      if (models['swapper'] != null) modelEntries['Swapper'] = _prettyModel(models['swapper'].toString());
      if (models['masker'] != null) modelEntries['Masker'] = _prettyModel(models['masker'].toString());
      if (models['restorer'] != null) modelEntries['Restorer'] = _prettyModel(models['restorer'].toString());
      if (models['upscaler'] != null && models['upscaler'] != 'none') {
        modelEntries['Upscaler'] = _prettyModel(models['upscaler'].toString());
      }
      if (models['embedder'] != null && models['embedder'] != 'none') {
        modelEntries['Embedder'] = _prettyModel(models['embedder'].toString());
      }
      if (models['executionMode'] != null && models['executionMode'].toString().isNotEmpty) {
        modelEntries['Runtime'] = models['executionMode'].toString();
      }
    }

    final tuningEntries = <String, String>{};
    void addPct(String k, String label) {
      final v = tuning[k];
      if (v is num) tuningEntries[label] = '${(v * 100).round()}%';
    }
    addPct('identityBlend', 'Identity Blend');
    addPct('skinMatch', 'Skin Match');
    addPct('relight', 'Relight');
    addPct('feather', 'Feather');
    addPct('antiMosaic', 'Anti-Mosaic');
    addPct('restoreStrength', 'Restore Strength');
    if (tuning['maskExpand'] is num) {
      tuningEntries['Mask Expand'] = '${((tuning['maskExpand'] as num) * 100).round()}%';
    }
    addPct('gazePreserve', 'Gaze Preserve');

    final toggleEntries = <String, String>{};
    toggles.forEach((k, v) {
      final label = switch (k) {
        'hdRestore' => 'HD Restore',
        'hdRestore256' => 'Keyframe HD Restore',
        'keepOcclusion' => 'Keep Glasses/Hair',
        'swapAllFaces' => 'Swap All Faces',
        'upscale4x' => '4× SPAN Upscale',
        'opticalFlowTracking' => 'Optical Flow 5pt',
        'temporalOccReuse' => 'Temporal Occ Reuse',
        'fast4TapShader' => '4-Tap Fast GLES',
        'identityReLock' => 'ArcFace Re-Lock',
        'keepPartialOnCancel' => 'Keep Partial',
        _ => k,
      };
      toggleEntries[label] = _fmtVal(v);
    });

    final vidEntries = <String, String>{};
    if (vid.isNotEmpty) {
      if (vid['editorOnlyNoSwap'] == true) vidEntries['Mode'] = 'Editor Only (No Swap)';
      if (vid['maxResolution'] != null) {
        final r = vid['maxResolution'];
        vidEntries['Target Res'] = r == 1920 ? 'Original' : '${r}p';
      }
      if (vid['fpsCap'] != null) {
        final f = vid['fpsCap'];
        vidEntries['FPS Cap'] = f == 0 ? 'Original' : '$f fps';
      }
      if (vid['keyframeInterval'] != null) vidEntries['Keyframe reuse limit'] = '${vid['keyframeInterval']} frames';
      if (vid['codec'] != null) vidEntries['Codec'] = vid['codec'].toString().toUpperCase();
      if (vid['bitrateMbps'] != null) vidEntries['Bitrate'] = '${vid['bitrateMbps']} Mbps';
      if (vid['speed'] != null) vidEntries['Speed'] = '${_fmtVal(vid['speed'])}× (${vid['speedRampCurve'] ?? 'flat'})';
      if (vid['dualFaceMode'] != null) vidEntries['Dual Face'] = vid['dualFaceMode'].toString();
    }

    final audioEntries = <String, String>{};
    if (audio.isNotEmpty) {
      if (audio['origVol'] is num) audioEntries['Orig Audio'] = '${((audio['origVol'] as num) * 100).round()}%';
      if (audio['hasBgm'] == true) {
        audioEntries['BGM'] = '${(((audio['bgmVol'] as num?) ?? 0.35) * 100).round()}% · Duck ${audio['autoDucking'] == true ? 'ON' : 'OFF'}';
      }
      if (audio['voiceFx'] != null && audio['voiceFx'] != 'none') audioEntries['Voice FX'] = audio['voiceFx'].toString();
      if ((audio['eqBass'] as num?)?.abs() != 0 || (audio['eqMid'] as num?)?.abs() != 0 || (audio['eqTreble'] as num?)?.abs() != 0) {
        audioEntries['EQ B/M/T'] = '${_fmtVal(audio['eqBass'])} / ${_fmtVal(audio['eqMid'])} / ${_fmtVal(audio['eqTreble'])}';
      }
    }

    final statEntries = <String, String>{};
    if (stats.isNotEmpty) {
      if (stats['width'] != null && stats['height'] != null) {
        statEntries['Resolution'] = '${stats['width']}×${stats['height']}';
      }
      if (stats['totalMs'] is num) statEntries['Total Time'] = '${(stats['totalMs'] as num).round()} ms';
      if (stats['totalSeconds'] is num) statEntries['Render Time'] = '${(stats['totalSeconds'] as num).toStringAsFixed(1)}s';
      if (stats['avgMs'] is num) statEntries['Avg Speed'] = '${(stats['avgMs'] as num).toStringAsFixed(1)} ms/f';
      if (stats['fps'] is num && (stats['fps'] as num) > 0) statEntries['Throughput'] = '${(stats['fps'] as num).toStringAsFixed(1)} fps';
      if (stats['frames'] is num) statEntries['Frames'] = '${stats['frames']}';
      if (stats['neuralRefreshRatio'] is num && stats['neuralRefreshes'] is num) {
        statEntries['Patch refresh'] = '${(stats['neuralRefreshRatio'] as num).toStringAsFixed(0)}% (${stats['neuralRefreshes']} successful)';
      }
      if (stats['onnxThreads'] != null) statEntries['CPU Threads'] = '${stats['onnxThreads']}';
      if (stats['swapMatchPct'] is num) statEntries['Face Match'] = '${(stats['swapMatchPct'] as num).toStringAsFixed(1)}%';
      if (src['personaName'] != null && src['personaName'].toString().isNotEmpty) {
        statEntries['Persona'] = src['personaName'].toString();
      }
    }

    final hasMeta = meta.isNotEmpty;

    return DraggableScrollableSheet(
      expand: false,
      initialChildSize: 0.72,
      maxChildSize: 0.94,
      minChildSize: 0.45,
      builder: (ctx, scrollCtrl) {
        return Padding(
          padding: const EdgeInsets.fromLTRB(18, 12, 18, 20),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Center(
                child: Container(
                  width: 40,
                  height: 4,
                  decoration: BoxDecoration(
                    color: cs.outlineVariant,
                    borderRadius: BorderRadius.circular(999),
                  ),
                ),
              ),
              const SizedBox(height: 12),
              Row(
                children: [
                  Icon(Icons.receipt_long_rounded, color: cs.primary),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(title, style: const TextStyle(fontSize: 16.5, fontWeight: FontWeight.w800)),
                        if (subtitle.isNotEmpty)
                          Text(subtitle, style: TextStyle(fontSize: 11.8, color: cs.onSurfaceVariant)),
                      ],
                    ),
                  ),
                  IconButton(
                    icon: const Icon(Icons.close_rounded),
                    onPressed: () => Navigator.pop(ctx),
                  ),
                ],
              ),
              const Divider(height: 18),
              Expanded(
                child: !hasMeta
                    ? Center(
                        child: Text(
                          'This item was saved before details were recorded.\nNew swaps will show the full recipe here.',
                          textAlign: TextAlign.center,
                          style: TextStyle(fontSize: 13, color: cs.onSurfaceVariant),
                        ),
                      )
                    : ListView(
                        controller: scrollCtrl,
                        children: [
                          _section(cs, Icons.hub_rounded, 'Models & Runtime', modelEntries),
                          _section(cs, Icons.tune_rounded, 'Tuned Sliders', tuningEntries),
                          _section(cs, Icons.toggle_on_rounded, 'Feature Toggles', toggleEntries),
                          _section(cs, Icons.movie_rounded, 'Video Configuration', vidEntries),
                          _section(cs, Icons.graphic_eq_rounded, 'Audio Studio', audioEntries),
                          _section(cs, Icons.speed_rounded, 'Output & Performance', statEntries),
                          _section(cs, Icons.assessment_rounded, 'V2 Render Report',
                              v2Report.map((key, value) => MapEntry(key, _fmtVal(value)))),
                        ],
                      ),
              ),
              if (hasMeta) ...[
                const SizedBox(height: 10),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    OutlinedButton.icon(
                      onPressed: () async {
                        await Clipboard.setData(ClipboardData(text: _buildPlainText()));
                        if (ctx.mounted) {
                          ScaffoldMessenger.of(ctx).showSnackBar(
                            const SnackBar(content: Text('Copied generation details to clipboard')),
                          );
                        }
                      },
                      icon: const Icon(Icons.copy_rounded, size: 17),
                      label: const Text('Copy Details'),
                    ),
                    if (onReuseSettings != null)
                      FilledButton.icon(
                        onPressed: () {
                          Navigator.pop(ctx);
                          onReuseSettings!(meta);
                        },
                        icon: const Icon(Icons.replay_rounded, size: 17),
                        label: Text(type == 'photo' ? 'Re-use in Studio' : 'Re-use in Video'),
                      ),
                    if (type == 'photo' && onSaveAsPreset != null)
                      FilledButton.tonalIcon(
                        onPressed: () {
                          Navigator.pop(ctx);
                          onSaveAsPreset!(meta);
                        },
                        icon: const Icon(Icons.bookmark_add_rounded, size: 17),
                        label: const Text('Save as Preset'),
                      ),
                  ],
                ),
              ],
            ],
          ),
        );
      },
    );
  }
}
