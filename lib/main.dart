import 'dart:async';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'screens/about_screen.dart';
import 'screens/first_launch_setup_screen.dart';
import 'screens/gallery_screen.dart';
import 'screens/models_hub_screen.dart';
import 'screens/settings_screen.dart';
import 'screens/studio_screen.dart';
import 'screens/video_swap_screen.dart';
import 'services/engine_bridge.dart';
import 'theme/app_theme.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const TurboSwapApp());
}

class TurboSwapApp extends StatefulWidget {
  const TurboSwapApp({super.key});

  @override
  State<TurboSwapApp> createState() => _TurboSwapAppState();
}

class _TurboSwapAppState extends State<TurboSwapApp>
    with SingleTickerProviderStateMixin, WidgetsBindingObserver {
  AppSettingsModel _settings = const AppSettingsModel();
  Color? _dynamicSeed;

  WarmUpInfo? _warmUp;
  StudioSnapshot _studio = const StudioSnapshot();
  EngineCapabilities _capabilities = const EngineCapabilities();
  ModelsSnapshot _models = const ModelsSnapshot(
    coreReady: false,
    mirrorUrl: '',
    totalInstalledBytes: 0,
    models: [],
  );

  bool _loading = true;
  bool _showOnboarding = false;
  int _tabIndex = 0;

  late final AnimationController _tabAnim = AnimationController(
    vsync: this,
    duration: const Duration(milliseconds: 165),
    value: 1.0,
  );
  final GlobalKey<GalleryVaultScreenState> _galleryKey = GlobalKey<GalleryVaultScreenState>();
  final GlobalKey<VideoSwapScreenState> _videoKey = GlobalKey<VideoSwapScreenState>();
  StreamSubscription<Map<dynamic, dynamic>>? _eventSub;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _initApp();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && !_loading) {
      _handlePendingLaunch();
    }
  }

  Future<void> _handlePendingLaunch() async {
    final pending = await EngineBridge.consumePendingLaunch();
    if (!mounted || pending.isEmpty) return;
    final tab = (pending['tab'] as num?)?.toInt();
    final sharedType = pending['sharedType']?.toString();
    if (sharedType == 'image' && pending['studio'] is Map) {
      setState(() {
        _studio = StudioSnapshot.fromMap(pending['studio'] as Map);
        _tabIndex = 0;
      });
    } else if (sharedType == 'video') {
      setState(() => _tabIndex = 1);
      _videoKey.currentState?.refresh();
    } else if (tab != null && tab >= 0 && tab <= 5) {
      _switchTab(tab);
    }
  }

  Future<void> _initApp() async {
    _eventSub = EngineBridge.modelEvents().listen((ev) {
      final id = ev['modelId']?.toString();
      if (id == null) return;
      final st = ev['status']?.toString();
      setState(() {
        final updated = _models.models
            .map((m) => m.id == id ? m.applyEvent(ev) : m)
            .toList();
        _models = ModelsSnapshot(
          coreReady: _models.coreReady,
          mirrorUrl: _models.mirrorUrl,
          totalInstalledBytes: updated.fold(0, (a, b) => a + b.installedBytes),
          previewCacheBytes: _models.previewCacheBytes,
          models: updated,
          capabilities: _models.capabilities,
        );
      });
      if (st == 'installed' || st == 'missing') {
        _refreshModels();
      }
    });

    final seed = await EngineBridge.getDynamicSeedColor();
    final wu = await EngineBridge.warmUp();
    final snap = await EngineBridge.getModelsStatus();
    if (!mounted) return;
    setState(() {
      _dynamicSeed = seed;
      _warmUp = wu;
      _settings = wu.settings;
      _studio = wu.studio;
      _capabilities = wu.capabilities;
      _models = snap;
      _showOnboarding = !wu.settings.onboardingCompleted;
      _loading = false;
    });
    await _handlePendingLaunch();
  }

  Future<void> _refreshModels() async {
    final snap = await EngineBridge.getModelsStatus();
    if (!mounted) return;
    setState(() {
      _models = snap;
      _capabilities = snap.capabilities;
    });
  }

  Future<void> _updateSettings(Map<String, dynamic> patch) async {
    final updated = await EngineBridge.updateSettings(patch);
    if (!mounted) return;
    setState(() => _settings = updated);
  }

  Future<void> _completeOnboarding({int openTab = 0}) async {
    await _updateSettings({'onboardingCompleted': true});
    if (!mounted) return;
    setState(() {
      _showOnboarding = false;
      _tabIndex = openTab;
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _eventSub?.cancel();
    _tabAnim.dispose();
    super.dispose();
  }

  void _switchTab(int idx) {
    if (idx == _tabIndex) return;
    HapticFeedback.selectionClick();
    setState(() => _tabIndex = idx);
    _tabAnim.forward(from: 0.0);
    if (idx == 2) _galleryKey.currentState?.refresh();
    if (idx == 3 || idx == 4) _refreshModels();
  }

  @override
  Widget build(BuildContext context) {
    final theme = AppTheme.buildTheme(
      isDark: _settings.themeMode != 'light',
      accentId: _settings.accentId,
      fontId: _settings.fontId,
      dynamicSeed: _dynamicSeed,
    );

    Widget home;
    if (_loading) {
      home = const Scaffold(
        body: Center(child: CircularProgressIndicator()),
      );
    } else if (_warmUp != null && !_warmUp!.supported) {
      final wu = _warmUp!;
      home = Scaffold(
        body: Center(
          child: Padding(
            padding: const EdgeInsets.all(24),
            child: Card(
              child: Padding(
                padding: const EdgeInsets.all(20),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(Icons.warning_amber_rounded, size: 42, color: theme.colorScheme.error),
                    const SizedBox(height: 12),
                    const Text(
                      'Device Not Supported',
                      style: TextStyle(fontSize: 20, fontWeight: FontWeight.w800),
                    ),
                    const SizedBox(height: 10),
                    Text(
                      'Requirements:\n'
                      '• Android 11–17 (Detected API ${wu.apiLevel})\n'
                      '• Minimum 4 GB RAM (Detected ${wu.ramGb.toStringAsFixed(2)} GB)\n'
                      '• Snapdragon, MediaTek, or Exynos SoC (${wu.chipset})',
                      style: const TextStyle(fontSize: 13.5, height: 1.5),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ),
      );
    } else if (_showOnboarding) {
      home = FirstLaunchSetupScreen(
        models: _models,
        warmUp: _warmUp,
        onRefreshModels: _refreshModels,
        onOpenModelsHub: () => _completeOnboarding(openTab: 3),
        onEnterStudio: () => _completeOnboarding(openTab: 0),
      );
    } else {
      final pages = [
        StudioScreen(
          settings: _settings,
          studio: _studio,
          capabilities: _capabilities,
          coreModelsReady: _models.coreReady,
          onStudioChanged: (snap) => setState(() => _studio = snap),
          onOpenModelsHub: () => _switchTab(3),
          onVaultUpdated: () => _galleryKey.currentState?.refresh(),
        ),
        VideoSwapScreen(
          key: _videoKey,
          settings: _settings,
          studio: _studio,
          coreModelsReady: _models.coreReady,
          onOpenGallery: () {
            _galleryKey.currentState?.refresh();
            _switchTab(2);
          },
          onVaultUpdated: () => _galleryKey.currentState?.refresh(),
          onSendFrameToStudio: (snap) {
            setState(() => _studio = snap);
            _switchTab(0);
          },
        ),
        GalleryVaultScreen(
          key: _galleryKey,
          settings: _settings,
          onUpdateSettings: _updateSettings,
          onSendPhotoToStudio: (snap) {
            setState(() => _studio = snap);
            _switchTab(0);
          },
          onJumpToStudio: () => _switchTab(0),
        ),
        ModelsHubScreen(
          snapshot: _models,
          settings: _settings,
          onRefresh: _refreshModels,
          onUpdateSettings: _updateSettings,
        ),
        SettingsScreen(
          settings: _settings,
          models: _models,
          dynamicSeed: _dynamicSeed,
          onUpdateSettings: _updateSettings,
          onOpenOnboarding: () => setState(() => _showOnboarding = true),
          onRefreshModels: _refreshModels,
        ),
        const AboutScreen(),
      ];

      final curvedTab = CurvedAnimation(parent: _tabAnim, curve: Curves.easeOutCubic);

      home = Scaffold(
        body: FadeTransition(
          opacity: Tween<double>(begin: 0.72, end: 1.0).animate(curvedTab),
          child: SlideTransition(
            position: Tween<Offset>(
              begin: const Offset(0.0, 0.01),
              end: Offset.zero,
            ).animate(curvedTab),
            child: IndexedStack(
              index: _tabIndex,
              children: pages,
            ),
          ),
        ),
        bottomNavigationBar: NavigationBar(
          selectedIndex: _tabIndex,
          labelBehavior: NavigationDestinationLabelBehavior.alwaysShow,
          onDestinationSelected: _switchTab,
          destinations: [
            const NavigationDestination(
              icon: Icon(Icons.auto_fix_high_outlined),
              selectedIcon: Icon(Icons.auto_fix_high_rounded),
              label: 'Studio',
            ),
            const NavigationDestination(
              icon: Icon(Icons.movie_outlined),
              selectedIcon: Icon(Icons.movie_rounded),
              label: 'Video',
            ),
            const NavigationDestination(
              icon: Icon(Icons.photo_library_outlined),
              selectedIcon: Icon(Icons.photo_library_rounded),
              label: 'Gallery',
            ),
            NavigationDestination(
              icon: Badge(
                isLabelVisible: !_models.coreReady,
                child: const Icon(Icons.hub_outlined),
              ),
              selectedIcon: const Icon(Icons.hub_rounded),
              label: 'Models',
            ),
            const NavigationDestination(
              icon: Icon(Icons.settings_outlined),
              selectedIcon: Icon(Icons.settings_rounded),
              label: 'Settings',
            ),
            const NavigationDestination(
              icon: Icon(Icons.info_outline_rounded),
              selectedIcon: Icon(Icons.info_rounded),
              label: 'About',
            ),
          ],
        ),
      );
    }

    return MaterialApp(
      title: 'TurboSwap',
      debugShowCheckedModeBanner: false,
      scrollBehavior: const MaterialScrollBehavior().copyWith(
        physics: const BouncingScrollPhysics(),
      ),
      theme: theme,
      home: home,
    );
  }
}
