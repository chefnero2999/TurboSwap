import 'dart:async';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'navigation_tabs.dart';
import 'screens/about_screen.dart';
import 'screens/first_launch_setup_screen.dart';
import 'screens/gallery_screen.dart';
import 'screens/lab_screen.dart';
import 'screens/models_hub_screen.dart';
import 'screens/settings_screen.dart';
import 'screens/studio_screen.dart';
import 'screens/video_swap_screen.dart';
import 'screens/v2_swap_screen.dart';
import 'services/engine_bridge.dart';
import 'theme/app_theme.dart';
import 'widgets/app_lock_gate.dart';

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
    with WidgetsBindingObserver {
  AppSettingsModel _settings = const AppSettingsModel();
  Color? _dynamicSeed;

  // Building a theme creates a color scheme and new state-property callbacks.
  // Keep it stable across navigation and other unrelated root rebuilds.
  (bool, String, String, Color?, bool)? _themeKey;
  ThemeData? _cachedTheme;

  ThemeData get _theme {
    final key = (
      _settings.themeMode != 'light',
      _settings.accentId,
      _settings.fontId,
      _dynamicSeed,
      _settings.materialThemeUi,
    );
    if (_themeKey != key || _cachedTheme == null) {
      _cachedTheme = AppTheme.buildTheme(
        isDark: key.$1,
        accentId: key.$2,
        fontId: key.$3,
        dynamicSeed: key.$4,
        materialUi: key.$5,
      );
      _themeKey = key;
    }
    return _cachedTheme!;
  }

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
  bool _tabSwipeLocked = false;
  late final PageController _pageCtrl = PageController(initialPage: 0);

  final GlobalKey<ScaffoldState> _navigationScaffoldKey = GlobalKey<ScaffoldState>();
  final GlobalKey<StudioScreenState> _studioKey = GlobalKey<StudioScreenState>();
  final GlobalKey<GalleryVaultScreenState> _galleryKey = GlobalKey<GalleryVaultScreenState>();
  final GlobalKey<VideoSwapScreenState> _videoKey = GlobalKey<VideoSwapScreenState>();
  StreamSubscription<Map<dynamic, dynamic>>? _eventSub;
  Timer? _menuStatusTimer;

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
      if (_pageCtrl.hasClients) _pageCtrl.jumpToPage(0);
    } else if (sharedType == 'video') {
      setState(() => _tabIndex = 1);
      if (_pageCtrl.hasClients) _pageCtrl.jumpToPage(1);
      _videoKey.currentState?.refresh();
    } else if (tab != null) {
      final destination = AppTab.fromShortcut(tab);
      if (destination != null) _switchTab(destination);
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
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_pageCtrl.hasClients) _pageCtrl.jumpToPage(openTab);
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _eventSub?.cancel();
    _menuStatusTimer?.cancel();
    _pageCtrl.dispose();
    super.dispose();
  }

  void _onTabSideEffects(int idx) {
    if (idx == AppTab.gallery) _galleryKey.currentState?.refresh();
    if (idx == AppTab.models || idx == AppTab.settings) _refreshModels();
  }

  void _switchTab(int idx) {
    if (idx == _tabIndex) return;
    HapticFeedback.selectionClick();
    setState(() => _tabIndex = idx);
    if (_pageCtrl.hasClients) {
      _pageCtrl.animateToPage(
        idx,
        duration: const Duration(milliseconds: 220),
        curve: Curves.easeOutCubic,
      );
    }
    _onTabSideEffects(idx);
  }

  @override
  Widget build(BuildContext context) {
    final theme = _theme;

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
        onOpenModelsHub: () => _completeOnboarding(openTab: AppTab.models),
        onEnterStudio: () => _completeOnboarding(openTab: 0),
      );
    } else {
      final pages = [
        _KeepAlivePage(
          child: StudioScreen(
            key: _studioKey,
            settings: _settings,
            studio: _studio,
            capabilities: _capabilities,
            coreModelsReady: _models.coreReady,
            onStudioChanged: (snap) => setState(() => _studio = snap),
            onOpenModelsHub: () => _switchTab(AppTab.models),
            onVaultUpdated: () => _galleryKey.currentState?.refresh(),
            onUpdateSettings: _updateSettings,
            onTabSwipeLockChanged: (locked) {
              if (_tabSwipeLocked != locked) setState(() => _tabSwipeLocked = locked);
            },
          ),
        ),
        _KeepAlivePage(
          child: VideoSwapScreen(
            key: _videoKey,
            settings: _settings,
            studio: _studio,
            coreModelsReady: _models.coreReady,
            models: _models,
            onOpenGallery: () {
              _galleryKey.currentState?.refresh();
              _switchTab(AppTab.gallery);
            },
            onVaultUpdated: () => _galleryKey.currentState?.refresh(),
            onSendFrameToStudio: (snap) {
              setState(() => _studio = snap);
              _switchTab(0);
            },
            onTabSwipeLockChanged: (locked) {
              if (_tabSwipeLocked != locked) setState(() => _tabSwipeLocked = locked);
            },
          ),
        ),
        _KeepAlivePage(child: V2SwapScreen(
          isVisible: _tabIndex == AppTab.v2,
          onOpenModelsHub: () => _switchTab(AppTab.models),
          // Restored: this screen can hold the tab still while the user paints. The
          // callback used to be supplied by the deleted Heimdal page; dropping it left
          // _tabSwipeLocked a field nothing could ever set.
          onTabSwipeLockChanged: (locked) {
            if (_tabSwipeLocked != locked) setState(() => _tabSwipeLocked = locked);
          },
        )),
        _KeepAlivePage(
          child: GalleryVaultScreen(
            key: _galleryKey,
            isVisible: _tabIndex == AppTab.gallery,
            settings: _settings,
            onUpdateSettings: _updateSettings,
            onSendPhotoToStudio: (snap) {
              setState(() => _studio = snap);
              _switchTab(0);
            },
            onSendVideoToEditor: () {
              _videoKey.currentState?.refresh();
              _switchTab(1);
            },
            onJumpToStudio: () => _switchTab(0),
            onReusePhotoRecipe: (meta) {
              _studioKey.currentState?.applyReuseRecipe(meta);
              _switchTab(0);
            },
            onReuseVideoRecipe: (meta) {
              _videoKey.currentState?.applyReuseRecipe(meta);
              _switchTab(1);
            },
          ),
        ),
        _KeepAlivePage(
          child: ModelsHubScreen(
            isVisible: _tabIndex == AppTab.models,
            snapshot: _models,
            settings: _settings,
            onRefresh: _refreshModels,
            onUpdateSettings: _updateSettings,
          ),
        ),
        _KeepAlivePage(
          child: SettingsScreen(
            settings: _settings,
            models: _models,
            dynamicSeed: _dynamicSeed,
            onUpdateSettings: _updateSettings,
            onOpenOnboarding: () => setState(() => _showOnboarding = true),
            onRefreshModels: _refreshModels,
          ),
        ),
        _KeepAlivePage(
          child: LabScreen(
            settings: _settings,
            onUpdateSettings: _updateSettings,
            onRefreshModels: _refreshModels,
          ),
        ),
        const _KeepAlivePage(child: AboutScreen()),
      ];

      home = Scaffold(
        key: _navigationScaffoldKey,
        body: Column(children: [
          Expanded(key: const ValueKey('navigation-pages'), child: Builder(builder: (pageContext) => MediaQuery.removePadding(
            context: pageContext,
            // Each page draws its own AppBar and there is no shell header consuming the
            // status-bar inset any more, so the pages must keep their own top padding.
            removeTop: false,
            child: PageView(
            controller: _pageCtrl,
            // Build 110c: the only horizontal pager left.
            //
            // This is the second pager the app has had on this axis, and until now both were
            // draggable. A horizontal drag starting on a section's tab strip or a crop slider
            // was claimed by whichever pager won the gesture arena that time, so the same
            // gesture sometimes changed section and sometimes left the tab - and it stole the
            // pinch gesture as well.
            //
            // Sections became tap-only in build 110 and the complaint did not change, because
            // they were never the pager that was winning: this one is. Tabs are switched by the
            // navigation bar and by app actions, neither of which needs a drag, so the drag is
            // removed here rather than papered over with a lock.
            //
            // `_tabSwipeLocked` stays in place as the single report from screens that are
            // mid-gesture; it is now always false in effect, and the honest thing is to keep the
            // field (so the Studio brush and V2 sliders keep working) while making the physics
            // constant. A one-pass refactor that deletes the plumbing is exactly the kind of
            // "tidy while you are in there" change that breaks the one-fix-per-build method.
            physics: const NeverScrollableScrollPhysics(),
            onPageChanged: (idx) {
              if (_tabIndex != idx) {
                HapticFeedback.selectionClick();
                setState(() => _tabIndex = idx);
                _onTabSideEffects(idx);
              }
            },
            children: pages,
          )))),
        ]),
        bottomNavigationBar: LayoutBuilder(
          builder: (context, constraints) => NavigationBar(
          selectedIndex: _tabIndex,
          labelBehavior: constraints.maxWidth < 480
              ? NavigationDestinationLabelBehavior.onlyShowSelected
              : NavigationDestinationLabelBehavior.alwaysShow,
          onDestinationSelected: _switchTab,
          destinations: [
            const NavigationDestination(icon: Icon(Icons.auto_fix_high_outlined), selectedIcon: Icon(Icons.auto_fix_high_rounded), label: 'Studio'),
            const NavigationDestination(icon: Icon(Icons.movie_outlined), selectedIcon: Icon(Icons.movie_rounded), label: 'Video'),
            const NavigationDestination(icon: Icon(Icons.face_retouching_natural_outlined), selectedIcon: Icon(Icons.face_retouching_natural), label: 'V2'),
            const NavigationDestination(icon: Icon(Icons.photo_library_outlined), selectedIcon: Icon(Icons.photo_library_rounded), label: 'Gallery'),
            NavigationDestination(icon: Badge(isLabelVisible: !_models.coreReady, child: const Icon(Icons.hub_outlined)), selectedIcon: const Icon(Icons.hub_rounded), label: 'Models'),
            const NavigationDestination(icon: Icon(Icons.settings_outlined), selectedIcon: Icon(Icons.settings_rounded), label: 'Settings'),
            const NavigationDestination(icon: Icon(Icons.science_outlined), selectedIcon: Icon(Icons.science_rounded), label: 'Lab'),
            const NavigationDestination(icon: Icon(Icons.info_outline_rounded), selectedIcon: Icon(Icons.info_rounded), label: 'About'),
          ],
        ),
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
      // Wraps every screen, including onboarding. It does nothing at all unless a PIN is
      // set AND the scope is set to the whole app, so the default Vault-only behaviour is
      // unchanged.
      home: AppLockGate(settings: _settings, child: home),
    );
  }
}

class _KeepAlivePage extends StatefulWidget {
  final Widget child;
  const _KeepAlivePage({required this.child});

  @override
  State<_KeepAlivePage> createState() => _KeepAlivePageState();
}

class _KeepAlivePageState extends State<_KeepAlivePage>
    with AutomaticKeepAliveClientMixin {
  @override
  bool get wantKeepAlive => true;

  @override
  Widget build(BuildContext context) {
    super.build(context);
    return widget.child;
  }
}
