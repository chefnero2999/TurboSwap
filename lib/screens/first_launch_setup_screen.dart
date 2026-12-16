import 'package:material_ui/material_ui.dart';
import '../services/engine_bridge.dart';

class FirstLaunchSetupScreen extends StatefulWidget {
  final ModelsSnapshot models;
  final WarmUpInfo? warmUp;
  final VoidCallback onRefreshModels;
  final VoidCallback onOpenModelsHub;
  final VoidCallback onEnterStudio;

  const FirstLaunchSetupScreen({
    super.key,
    required this.models,
    required this.warmUp,
    required this.onRefreshModels,
    required this.onOpenModelsHub,
    required this.onEnterStudio,
  });

  @override
  State<FirstLaunchSetupScreen> createState() => _FirstLaunchSetupScreenState();
}

class _FirstLaunchSetupScreenState extends State<FirstLaunchSetupScreen> {
  final PageController _pageCtrl = PageController();
  int _page = 0;

  @override
  void dispose() {
    _pageCtrl.dispose();
    super.dispose();
  }

  String _fmtMb(int bytes) => '${(bytes / (1024 * 1024)).toStringAsFixed(0)} MB';

  void _nextSlide() {
    if (_page < 2) {
      _pageCtrl.animateToPage(
        _page + 1,
        duration: const Duration(milliseconds: 320),
        curve: Curves.easeOutCubic,
      );
    } else {
      widget.onEnterStudio();
    }
  }

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    final coreModels = widget.models.models
        .where((m) => m.id == 'arcface' || m.id == 'crossface' || m.id == 'hififace')
        .toList();
    final recModels = widget.models.models
        .where((m) => m.id == 'bisenet' || m.id == 'gpen')
        .toList();
    final anyDownloading = widget.models.models.any((m) => m.downloading);

    return Scaffold(
      body: SafeArea(
        child: Column(
          children: [
            // Top bar with Skip
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 12, 16, 4),
              child: Row(
                children: [
                  ClipRRect(
                    borderRadius: BorderRadius.circular(10),
                    child: Image.asset('assets/brand/icon_192.png', width: 32, height: 32),
                  ),
                  const SizedBox(width: 10),
                  const Text(
                    'TurboSwap Studio',
                    style: TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
                  ),
                  const Spacer(),
                  if (_page < 2)
                    TextButton(
                      onPressed: () {
                        _pageCtrl.animateToPage(
                          2,
                          duration: const Duration(milliseconds: 300),
                          curve: Curves.easeOutCubic,
                        );
                      },
                      child: const Text('Skip to Setup'),
                    )
                  else
                    TextButton(
                      onPressed: widget.onEnterStudio,
                      child: const Text('Enter Studio'),
                    ),
                ],
              ),
            ),

            // 3-Slide Carousel
            Expanded(
              child: PageView(
                controller: _pageCtrl,
                onPageChanged: (idx) => setState(() => _page = idx),
                children: [
                  _buildSlide1(cs),
                  _buildSlide2(cs),
                  _buildSlide3(cs, coreModels, recModels, anyDownloading),
                ],
              ),
            ),

            // Bottom Indicator & Navigation
            Padding(
              padding: const EdgeInsets.fromLTRB(20, 8, 20, 18),
              child: Row(
                children: [
                  Row(
                    children: List.generate(3, (i) {
                      final active = i == _page;
                      return AnimatedContainer(
                        duration: const Duration(milliseconds: 220),
                        margin: const EdgeInsets.only(right: 8),
                        height: 8,
                        width: active ? 26 : 8,
                        decoration: BoxDecoration(
                          color: active ? cs.primary : cs.surfaceContainerHighest,
                          borderRadius: BorderRadius.circular(999),
                        ),
                      );
                    }),
                  ),
                  const Spacer(),
                  if (_page > 0) ...[
                    OutlinedButton(
                      onPressed: () {
                        _pageCtrl.previousPage(
                          duration: const Duration(milliseconds: 280),
                          curve: Curves.easeOutCubic,
                        );
                      },
                      child: const Text('Back'),
                    ),
                    const SizedBox(width: 10),
                  ],
                  FilledButton.icon(
                    onPressed: _nextSlide,
                    icon: Icon(_page < 2 ? Icons.arrow_forward_rounded : Icons.auto_awesome_rounded, size: 18),
                    label: Text(_page < 2 ? 'Next' : 'Enter Studio'),
                  ),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildSlide1(ColorScheme cs) {
    final wu = widget.warmUp;
    return ListView(
      padding: const EdgeInsets.fromLTRB(22, 16, 22, 12),
      children: [
        Center(
          child: Container(
            padding: const EdgeInsets.all(18),
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(32),
              gradient: LinearGradient(
                begin: Alignment.topLeft,
                end: Alignment.bottomRight,
                colors: [
                  cs.primary.withValues(alpha: 0.22),
                  cs.secondary.withValues(alpha: 0.14),
                ],
              ),
              border: Border.all(color: cs.primary.withValues(alpha: 0.35)),
            ),
            child: ClipRRect(
              borderRadius: BorderRadius.circular(24),
              child: Image.asset('assets/brand/icon_192.png', width: 108, height: 108),
            ),
          ),
        ),
        const SizedBox(height: 24),
        Text(
          'Zero-Cloud Neural\nFace Studio',
          textAlign: TextAlign.center,
          style: TextStyle(
            fontSize: 28,
            fontWeight: FontWeight.w800,
            height: 1.15,
            letterSpacing: -0.6,
            color: cs.onSurface,
          ),
        ),
        const SizedBox(height: 12),
        Text(
          'Face swaps run fully on your phone. No uploads, no account.',
          textAlign: TextAlign.center,
          style: TextStyle(fontSize: 14, height: 1.5, color: cs.onSurfaceVariant),
        ),
        const SizedBox(height: 22),
        _FeatureHighlightCard(
          icon: Icons.security_rounded,
          title: 'Private & Local',
          subtitle: 'Photos never leave your phone. Weights stay in app storage.',
          color: cs.primary,
        ),
        const SizedBox(height: 10),
        _FeatureHighlightCard(
          icon: Icons.blur_off_rounded,
          title: 'Anti-Mosaic Mitchell-Netravali Pipeline',
          subtitle: 'Cleans up blocky patches and restores skin detail up to 512px.',
          color: cs.secondary,
        ),
        if (wu != null) ...[
          const SizedBox(height: 10),
          _FeatureHighlightCard(
            icon: Icons.memory_rounded,
            title: '${wu.chipset} Ready',
            subtitle: '${wu.ramGb.toStringAsFixed(1)} GB RAM · ${wu.gpuProfile}',
            color: const Color(0xFF10B981),
          ),
        ],
        const SizedBox(height: 12),
        _FeatureHighlightCard(
          icon: Icons.gavel_rounded,
          title: 'Lawful & Consensual Use Only',
          subtitle: 'Use it lawfully, and only with people who agreed. Provided as is, with no liability.',
          color: cs.tertiary,
        ),
      ],
    );
  }

  Widget _buildSlide2(ColorScheme cs) {
    return ListView(
      padding: const EdgeInsets.fromLTRB(22, 18, 22, 12),
      children: [
        Container(
          padding: const EdgeInsets.all(20),
          decoration: BoxDecoration(
            borderRadius: BorderRadius.circular(24),
            gradient: LinearGradient(
              colors: [
                cs.primary.withValues(alpha: 0.18),
                cs.tertiary.withValues(alpha: 0.14),
              ],
            ),
            border: Border.all(color: cs.outlineVariant.withValues(alpha: 0.7)),
          ),
          child: Row(
            children: [
              Icon(Icons.collections_bookmark_rounded, size: 42, color: cs.primary),
              const SizedBox(width: 16),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text(
                      'Multi-Source & Batch Queue',
                      style: TextStyle(fontSize: 18, fontWeight: FontWeight.w800),
                    ),
                    const SizedBox(height: 4),
                    Text(
                      'Combine several photos into one face, or pair each source with its own target.',
                      style: TextStyle(fontSize: 13, height: 1.4, color: cs.onSurfaceVariant),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 16),
        _FeatureHighlightCard(
          icon: Icons.groups_rounded,
          title: 'Swap All Faces & Tap-to-Pick',
          subtitle: 'Tap a face in a group photo, or swap every face at once.',
          color: cs.primary,
        ),
        const SizedBox(height: 10),
        _FeatureHighlightCard(
          icon: Icons.history_rounded,
          title: 'Undo / Redo & Quick Save',
          subtitle: 'Undo and redo any change, and export up to 4096px.',
          color: cs.secondary,
        ),
        const SizedBox(height: 10),
        const _FeatureHighlightCard(
          icon: Icons.palette_rounded,
          title: 'Custom Themes, Fonts & Models',
          subtitle: 'Dark or light, 6 accents, 5 fonts, and all three swappers in Settings.',
          color: Color(0xFFF59E0B),
        ),
      ],
    );
  }

  Widget _buildSlide3(
    ColorScheme cs,
    List<ModelCatalogEntry> coreModels,
    List<ModelCatalogEntry> recModels,
    bool anyDownloading,
  ) {
    return ListView(
      padding: const EdgeInsets.fromLTRB(20, 12, 20, 12),
      children: [
        Card(
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Icon(
                      widget.models.coreReady ? Icons.check_circle_rounded : Icons.cloud_download_rounded,
                      color: widget.models.coreReady ? const Color(0xFF10B981) : cs.primary,
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Text(
                        widget.models.coreReady
                            ? 'Core Neural Models Installed!'
                            : 'Download Core Neural Stack (~400 MB)',
                        style: const TextStyle(fontSize: 16, fontWeight: FontWeight.w800),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                Text(
                  'Resumable direct downloads from Hugging Face (or local .onnx import in the Models Hub).',
                  style: TextStyle(fontSize: 12.5, color: cs.onSurfaceVariant),
                ),
                const SizedBox(height: 12),
                for (final m in coreModels) _buildMiniModelRow(cs, m),
                const Divider(height: 20),
                Text(
                  'Recommended Quality Add-Ons',
                  style: TextStyle(fontSize: 12, fontWeight: FontWeight.w700, color: cs.onSurfaceVariant),
                ),
                const SizedBox(height: 8),
                for (final m in recModels) _buildMiniModelRow(cs, m),
              ],
            ),
          ),
        ),
        const SizedBox(height: 14),
        FilledButton.icon(
          onPressed: anyDownloading
              ? () => EngineBridge.cancelDownload()
              : () => EngineBridge.startDownload(
                    [...coreModels, ...recModels].where((m) => !m.installed).map((m) => m.id).toList(),
                  ),
          icon: Icon(anyDownloading ? Icons.stop_rounded : Icons.download_rounded),
          label: Text(
            anyDownloading
                ? 'Pause Downloads'
                : (widget.models.coreReady ? 'Download Add-Ons' : 'Download Core + Add-Ons'),
          ),
          style: FilledButton.styleFrom(minimumSize: const Size.fromHeight(48)),
        ),
        const SizedBox(height: 10),
        Row(
          children: [
            Expanded(
              child: OutlinedButton.icon(
                onPressed: widget.onOpenModelsHub,
                icon: const Icon(Icons.hub_rounded, size: 18),
                label: const Text('Open Models Hub'),
              ),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: OutlinedButton.icon(
                onPressed: () async {
                  final res = await EngineBridge.importOnnxFile();
                  if (res['ok'] == true) widget.onRefreshModels();
                },
                icon: const Icon(Icons.folder_open_rounded, size: 18),
                label: const Text('Import .onnx'),
              ),
            ),
          ],
        ),
      ],
    );
  }

  Widget _buildMiniModelRow(ColorScheme cs, ModelCatalogEntry m) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 10),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                m.installed ? Icons.check_circle_rounded : Icons.circle_outlined,
                size: 17,
                color: m.installed ? const Color(0xFF10B981) : cs.onSurfaceVariant,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  m.title,
                  style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w700),
                ),
              ),
              Text(
                m.installed
                    ? _fmtMb(m.installedBytes)
                    : (m.downloading
                        ? '${(m.progress * 100).toStringAsFixed(0)}%'
                        : _fmtMb(m.expectedBytes)),
                style: TextStyle(fontSize: 12, fontWeight: FontWeight.w600, color: cs.onSurfaceVariant),
              ),
            ],
          ),
          if (m.downloading) ...[
            const SizedBox(height: 5),
            ClipRRect(
              borderRadius: BorderRadius.circular(999),
              child: LinearProgressIndicator(value: m.progress, minHeight: 5),
            ),
          ],
          if (m.error.isNotEmpty) ...[
            const SizedBox(height: 3),
            Text(m.error, style: TextStyle(fontSize: 11, color: cs.error)),
          ],
        ],
      ),
    );
  }
}

class _FeatureHighlightCard extends StatelessWidget {
  final IconData icon;
  final String title;
  final String subtitle;
  final Color color;

  const _FeatureHighlightCard({
    required this.icon,
    required this.title,
    required this.subtitle,
    required this.color,
  });

  @override
  Widget build(BuildContext context) {
    final cs = Theme.of(context).colorScheme;
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(14),
        child: Row(
          children: [
            Container(
              width: 42,
              height: 42,
              decoration: BoxDecoration(
                color: color.withValues(alpha: 0.15),
                borderRadius: BorderRadius.circular(12),
              ),
              child: Icon(icon, color: color, size: 22),
            ),
            const SizedBox(width: 13),
            Expanded(
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(title, style: const TextStyle(fontSize: 14, fontWeight: FontWeight.w700)),
                  const SizedBox(height: 2),
                  Text(subtitle, style: TextStyle(fontSize: 12.2, color: cs.onSurfaceVariant, height: 1.35)),
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}
