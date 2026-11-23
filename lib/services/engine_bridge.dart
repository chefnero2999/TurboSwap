import 'package:flutter/services.dart';

class AppSettingsModel {
  final String themeMode; // "dark" | "light"
  final String accentId;
  final String fontId;
  final int onnxThreads;
  final int previewMaxSide;
  final String exportFormat; // "png" | "jpeg"
  final int exportJpegQuality;
  final String activeSwapper;
  final String activeMasker;
  final String activeRestorer;
  final double defaultSkinMatch;
  final double defaultRelight;
  final double defaultFeather;
  final double defaultAntiMosaic;
  final double defaultRestoreStrength;
  final double defaultIdentityBlend;
  final bool defaultHdRestore;
  final bool defaultKeepOcclusion;
  final String defaultVideoMode;
  final int defaultVideoResolution;
  final int defaultVideoKeyframe;
  final int defaultVideoFpsCap;
  final bool defaultVideoLivePreview;
  final bool defaultVideoShowMetrics;
  final bool defaultVideoFaceRecMetric;
  final bool autoSavePartialVideo;
  final bool hapticsEnabled;
  final bool smoothAnimations;
  final bool compactUiMode;
  final bool onboardingCompleted;
  // v0.13.0 Deep Settings
  final String powerProfile; // "eco" | "balanced" | "max_turbo"
  final int videoBitrateMbps;
  final String videoCodec; // "h264" | "hevc"
  final bool useOrtCache;
  final bool useNnapi;
  final bool bigCorePinning;
  final bool wifiOnlyDownloads;
  final double defaultMaskExpand;
  final double defaultGazePreserve;
  final bool thermalGuard;
  final bool batteryGuard;
  final bool vaultPinSet;
  final bool biometricLock;
  final bool defaultAudioDucking;
  final bool defaultBlurredPad;
  final String studioLastFilter;
  final String studioRecipesJson;
  final bool strictOfflineMode;
  final bool debugLoggingEnabled;
  final String devEmail;

  const AppSettingsModel({
    this.themeMode = 'dark',
    this.accentId = 'cyberTeal',
    this.fontId = 'plusJakarta',
    this.onnxThreads = 4,
    this.previewMaxSide = 1280,
    this.exportFormat = 'png',
    this.exportJpegQuality = 95,
    this.activeSwapper = 'auto',
    this.activeMasker = 'auto',
    this.activeRestorer = 'auto',
    this.defaultSkinMatch = 0.94,
    this.defaultRelight = 0.85,
    this.defaultFeather = 0.78,
    this.defaultAntiMosaic = 0.65,
    this.defaultRestoreStrength = 0.72,
    this.defaultIdentityBlend = 1.0,
    this.defaultHdRestore = true,
    this.defaultKeepOcclusion = true,
    this.defaultVideoMode = 'adaptive_neural',
    this.defaultVideoResolution = 720,
    this.defaultVideoKeyframe = 3,
    this.defaultVideoFpsCap = 24,
    this.defaultVideoLivePreview = true,
    this.defaultVideoShowMetrics = true,
    this.defaultVideoFaceRecMetric = false,
    this.autoSavePartialVideo = true,
    this.hapticsEnabled = true,
    this.smoothAnimations = true,
    this.compactUiMode = false,
    this.onboardingCompleted = false,
    this.powerProfile = 'balanced',
    this.videoBitrateMbps = 10,
    this.videoCodec = 'h264',
    this.useOrtCache = true,
    this.useNnapi = false,
    this.bigCorePinning = true,
    this.wifiOnlyDownloads = false,
    this.defaultMaskExpand = 0.0,
    this.defaultGazePreserve = 0.0,
    this.thermalGuard = true,
    this.batteryGuard = true,
    this.vaultPinSet = false,
    this.biometricLock = false,
    this.defaultAudioDucking = true,
    this.defaultBlurredPad = true,
    this.studioLastFilter = 'none',
    this.studioRecipesJson = '[]',
    this.strictOfflineMode = false,
    this.debugLoggingEnabled = false,
    this.devEmail = 'turboswap.dev@gmail.com',
  });

  factory AppSettingsModel.fromMap(Map<dynamic, dynamic> m) {
    return AppSettingsModel(
      themeMode: m['themeMode']?.toString() ?? 'dark',
      accentId: m['accentId']?.toString() ?? 'cyberTeal',
      fontId: m['fontId']?.toString() ?? 'plusJakarta',
      onnxThreads: (m['onnxThreads'] as num?)?.toInt() ?? 4,
      previewMaxSide: (m['previewMaxSide'] as num?)?.toInt() ?? 1280,
      exportFormat: m['exportFormat']?.toString() ?? 'png',
      exportJpegQuality: (m['exportJpegQuality'] as num?)?.toInt() ?? 95,
      activeSwapper: m['activeSwapper']?.toString() ?? 'auto',
      activeMasker: m['activeMasker']?.toString() ?? 'auto',
      activeRestorer: m['activeRestorer']?.toString() ?? 'auto',
      defaultSkinMatch: (m['defaultSkinMatch'] as num?)?.toDouble() ?? 0.94,
      defaultRelight: (m['defaultRelight'] as num?)?.toDouble() ?? 0.85,
      defaultFeather: (m['defaultFeather'] as num?)?.toDouble() ?? 0.78,
      defaultAntiMosaic: (m['defaultAntiMosaic'] as num?)?.toDouble() ?? 0.65,
      defaultRestoreStrength: (m['defaultRestoreStrength'] as num?)?.toDouble() ?? 0.72,
      defaultIdentityBlend: (m['defaultIdentityBlend'] as num?)?.toDouble() ?? 1.0,
      defaultHdRestore: m['defaultHdRestore'] != false,
      defaultKeepOcclusion: m['defaultKeepOcclusion'] != false,
      defaultVideoMode: m['defaultVideoMode']?.toString() ?? 'adaptive_neural',
      defaultVideoResolution: (m['defaultVideoResolution'] as num?)?.toInt() ?? 720,
      defaultVideoKeyframe: (m['defaultVideoKeyframe'] as num?)?.toInt() ?? 3,
      defaultVideoFpsCap: (m['defaultVideoFpsCap'] as num?)?.toInt() ?? 24,
      defaultVideoLivePreview: m['defaultVideoLivePreview'] != false,
      defaultVideoShowMetrics: m['defaultVideoShowMetrics'] != false,
      defaultVideoFaceRecMetric: m['defaultVideoFaceRecMetric'] == true,
      autoSavePartialVideo: m['autoSavePartialVideo'] != false,
      hapticsEnabled: m['hapticsEnabled'] != false,
      smoothAnimations: m['smoothAnimations'] != false,
      compactUiMode: m['compactUiMode'] == true,
      onboardingCompleted: m['onboardingCompleted'] == true,
      powerProfile: m['powerProfile']?.toString() ?? 'balanced',
      videoBitrateMbps: (m['videoBitrateMbps'] as num?)?.toInt() ?? 10,
      videoCodec: m['videoCodec']?.toString() ?? 'h264',
      useOrtCache: m['useOrtCache'] != false,
      useNnapi: m['useNnapi'] == true,
      bigCorePinning: m['bigCorePinning'] != false,
      wifiOnlyDownloads: m['wifiOnlyDownloads'] == true,
      defaultMaskExpand: (m['defaultMaskExpand'] as num?)?.toDouble() ?? 0.0,
      defaultGazePreserve: (m['defaultGazePreserve'] as num?)?.toDouble() ?? 0.0,
      thermalGuard: m['thermalGuard'] != false,
      batteryGuard: m['batteryGuard'] != false,
      vaultPinSet: m['vaultPinSet'] == true,
      biometricLock: m['biometricLock'] == true,
      defaultAudioDucking: m['defaultAudioDucking'] != false,
      defaultBlurredPad: m['defaultBlurredPad'] != false,
      studioLastFilter: m['studioLastFilter']?.toString() ?? 'none',
      studioRecipesJson: m['studioRecipesJson']?.toString() ?? '[]',
      strictOfflineMode: m['strictOfflineMode'] == true,
      debugLoggingEnabled: m['debugLoggingEnabled'] == true,
      devEmail: m['devEmail']?.toString() ?? 'turboswap.dev@gmail.com',
    );
  }
}

class EngineCapabilities {
  final bool ready;
  final bool hasHifi;
  final bool hasHyper;
  final bool hasSim;
  final bool hasMasker;
  final bool hasBiSeNet;
  final bool hasXSeg;
  final bool hasRestorer;
  final bool hasGpen;
  final bool hasGfpgan;
  final bool hasUpscaler;
  final String executionMode;

  const EngineCapabilities({
    this.ready = false,
    this.hasHifi = false,
    this.hasHyper = false,
    this.hasSim = false,
    this.hasMasker = false,
    this.hasBiSeNet = false,
    this.hasXSeg = false,
    this.hasRestorer = false,
    this.hasGpen = false,
    this.hasGfpgan = false,
    this.hasUpscaler = false,
    this.executionMode = 'ARM64 NEON',
  });

  factory EngineCapabilities.fromMap(Map<dynamic, dynamic> m) {
    return EngineCapabilities(
      ready: m['ready'] == true,
      hasHifi: m['hasHifi'] == true,
      hasHyper: m['hasHyper'] == true,
      hasSim: m['hasSim'] == true,
      hasMasker: m['hasMasker'] == true,
      hasBiSeNet: m['hasBiSeNet'] == true,
      hasXSeg: m['hasXSeg'] == true,
      hasRestorer: m['hasRestorer'] == true,
      hasGpen: m['hasGpen'] == true,
      hasGfpgan: m['hasGfpgan'] == true,
      hasUpscaler: m['hasUpscaler'] == true,
      executionMode: m['executionMode']?.toString() ?? 'ARM64 NEON',
    );
  }
}

class DetectedFace {
  final int index;
  final bool selected;
  final double left;
  final double top;
  final double right;
  final double bottom;
  final double confidence;

  const DetectedFace({
    required this.index,
    required this.selected,
    required this.left,
    required this.top,
    required this.right,
    required this.bottom,
    required this.confidence,
  });

  factory DetectedFace.fromMap(Map<dynamic, dynamic> m) {
    return DetectedFace(
      index: (m['index'] as num?)?.toInt() ?? 0,
      selected: m['selected'] == true,
      left: (m['left'] as num?)?.toDouble() ?? 0.0,
      top: (m['top'] as num?)?.toDouble() ?? 0.0,
      right: (m['right'] as num?)?.toDouble() ?? 1.0,
      bottom: (m['bottom'] as num?)?.toDouble() ?? 1.0,
      confidence: (m['confidence'] as num?)?.toDouble() ?? 0.0,
    );
  }
}

class SourceItemInfo {
  final String id;
  final int index;
  final String path;
  final int width;
  final int height;
  final int selectedFaceIndex;
  final List<DetectedFace> faces;
  final bool ready;

  const SourceItemInfo({
    required this.id,
    required this.index,
    required this.path,
    required this.width,
    required this.height,
    required this.selectedFaceIndex,
    required this.faces,
    required this.ready,
  });

  factory SourceItemInfo.fromMap(Map<dynamic, dynamic> m) {
    final facesList = (m['faces'] as List<dynamic>? ?? const [])
        .map((e) => DetectedFace.fromMap(e as Map<dynamic, dynamic>))
        .toList();
    return SourceItemInfo(
      id: m['id']?.toString() ?? '',
      index: (m['index'] as num?)?.toInt() ?? 0,
      path: m['path']?.toString() ?? '',
      width: (m['width'] as num?)?.toInt() ?? 0,
      height: (m['height'] as num?)?.toInt() ?? 0,
      selectedFaceIndex: (m['selectedFaceIndex'] as num?)?.toInt() ?? 0,
      faces: facesList,
      ready: m['ready'] == true,
    );
  }
}

class TargetItemInfo {
  final String id;
  final int index;
  final String path;
  final String? resultPath;
  final int width;
  final int height;
  final int selectedFaceIndex;
  final List<DetectedFace> faces;
  final Map<int, String> facePersonas;
  final bool ready;
  final bool needsManualRescue;
  final String batchStatus;
  final double confidence;
  final double visibleRatio;

  const TargetItemInfo({
    required this.id,
    required this.index,
    required this.path,
    this.resultPath,
    required this.width,
    required this.height,
    required this.selectedFaceIndex,
    required this.faces,
    this.facePersonas = const {},
    required this.ready,
    required this.needsManualRescue,
    this.batchStatus = 'ready',
    required this.confidence,
    required this.visibleRatio,
  });

  factory TargetItemInfo.fromMap(Map<dynamic, dynamic> m) {
    final facesList = (m['faces'] as List<dynamic>? ?? const [])
        .map((e) => DetectedFace.fromMap(e as Map<dynamic, dynamic>))
        .toList();
    final fpRaw = (m['facePersonas'] as Map?) ?? const {};
    final fpMap = <int, String>{};
    for (final e in fpRaw.entries) {
      final k = int.tryParse(e.key.toString());
      if (k != null && e.value != null) fpMap[k] = e.value.toString();
    }
    return TargetItemInfo(
      id: m['id']?.toString() ?? '',
      index: (m['index'] as num?)?.toInt() ?? 0,
      path: m['path']?.toString() ?? '',
      resultPath: m['resultPath']?.toString(),
      width: (m['width'] as num?)?.toInt() ?? 0,
      height: (m['height'] as num?)?.toInt() ?? 0,
      selectedFaceIndex: (m['selectedFaceIndex'] as num?)?.toInt() ?? 0,
      faces: facesList,
      facePersonas: fpMap,
      ready: m['ready'] == true,
      needsManualRescue: m['needsManualRescue'] == true,
      batchStatus: m['batchStatus']?.toString() ?? 'ready',
      confidence: (m['confidence'] as num?)?.toDouble() ?? 0.0,
      visibleRatio: (m['visibleRatio'] as num?)?.toDouble() ?? 0.0,
    );
  }
}

class StudioSnapshot {
  final List<SourceItemInfo> sources;
  final List<SourceItemInfo> sides;
  final List<TargetItemInfo> targets;
  final int activeTargetIndex;
  final String? activePersonaId;
  final String? activePersonaName;
  final bool srcReady;
  final bool targetReady;
  final bool neuralReady;

  const StudioSnapshot({
    this.sources = const [],
    this.sides = const [],
    this.targets = const [],
    this.activeTargetIndex = 0,
    this.activePersonaId,
    this.activePersonaName,
    this.srcReady = false,
    this.targetReady = false,
    this.neuralReady = false,
  });

  TargetItemInfo? get activeTarget =>
      (activeTargetIndex >= 0 && activeTargetIndex < targets.length)
          ? targets[activeTargetIndex]
          : (targets.isNotEmpty ? targets.first : null);

  factory StudioSnapshot.fromMap(Map<dynamic, dynamic> m) {
    return StudioSnapshot(
      sources: (m['sources'] as List<dynamic>? ?? const [])
          .map((e) => SourceItemInfo.fromMap(e as Map<dynamic, dynamic>))
          .toList(),
      sides: (m['sides'] as List<dynamic>? ?? const [])
          .map((e) => SourceItemInfo.fromMap(e as Map<dynamic, dynamic>))
          .toList(),
      targets: (m['targets'] as List<dynamic>? ?? const [])
          .map((e) => TargetItemInfo.fromMap(e as Map<dynamic, dynamic>))
          .toList(),
      activeTargetIndex: (m['activeTargetIndex'] as num?)?.toInt() ?? 0,
      activePersonaId: m['activePersonaId']?.toString(),
      activePersonaName: m['activePersonaName']?.toString(),
      srcReady: m['srcReady'] == true,
      targetReady: m['targetReady'] == true,
      neuralReady: m['neuralReady'] == true,
    );
  }
}

class VaultItemModel {
  final String id;
  final String type; // "photo" | "video" | "gif"
  final String status; // "completed" | "partial"
  final int createdAtMs;
  final String filePath;
  final String thumbPath;
  final String origPath;
  final String title;
  final String subtitle;
  final int width;
  final int height;
  final int frames;
  final int durationMs;
  final int sizeBytes;
  final bool favorite;
  final String folder;
  final String tags;
  final bool trashed;

  const VaultItemModel({
    required this.id,
    required this.type,
    required this.status,
    required this.createdAtMs,
    required this.filePath,
    required this.thumbPath,
    required this.origPath,
    required this.title,
    required this.subtitle,
    required this.width,
    required this.height,
    required this.frames,
    required this.durationMs,
    required this.sizeBytes,
    this.favorite = false,
    this.folder = 'Default',
    this.tags = '',
    this.trashed = false,
  });

  factory VaultItemModel.fromMap(Map<dynamic, dynamic> m) {
    return VaultItemModel(
      id: m['id']?.toString() ?? '',
      type: m['type']?.toString() ?? 'photo',
      status: m['status']?.toString() ?? 'completed',
      createdAtMs: (m['createdAtMs'] as num?)?.toInt() ?? 0,
      filePath: m['filePath']?.toString() ?? '',
      thumbPath: m['thumbPath']?.toString() ?? '',
      origPath: m['origPath']?.toString() ?? '',
      title: m['title']?.toString() ?? '',
      subtitle: m['subtitle']?.toString() ?? '',
      width: (m['width'] as num?)?.toInt() ?? 0,
      height: (m['height'] as num?)?.toInt() ?? 0,
      frames: (m['frames'] as num?)?.toInt() ?? 0,
      durationMs: (m['durationMs'] as num?)?.toInt() ?? 0,
      sizeBytes: (m['sizeBytes'] as num?)?.toInt() ?? 0,
      favorite: m['favorite'] == true,
      folder: m['folder']?.toString() ?? 'Default',
      tags: m['tags']?.toString() ?? '',
      trashed: m['trashed'] == true,
    );
  }
}

class FacePersonaModel {
  final String id;
  final String name;
  final String avatarPath;
  final int sourceCount;
  final int createdAtMs;

  const FacePersonaModel({
    required this.id,
    required this.name,
    required this.avatarPath,
    required this.sourceCount,
    required this.createdAtMs,
  });

  factory FacePersonaModel.fromMap(Map<dynamic, dynamic> m) {
    return FacePersonaModel(
      id: m['id']?.toString() ?? '',
      name: m['name']?.toString() ?? 'Persona',
      avatarPath: m['avatarPath']?.toString() ?? '',
      sourceCount: (m['sourceCount'] as num?)?.toInt() ?? 1,
      createdAtMs: (m['createdAtMs'] as num?)?.toInt() ?? 0,
    );
  }
}

class WarmUpInfo {
  final bool supported;
  final int apiLevel;
  final double ramGb;
  final int ramMb;
  final String chipset;
  final String socLabel;
  final String gpuProfile;
  final bool coreModelsReady;
  final EngineCapabilities capabilities;
  final AppSettingsModel settings;
  final StudioSnapshot studio;
  final String versionName;
  final int versionCode;

  const WarmUpInfo({
    required this.supported,
    required this.apiLevel,
    required this.ramGb,
    required this.ramMb,
    required this.chipset,
    required this.socLabel,
    required this.gpuProfile,
    required this.coreModelsReady,
    required this.capabilities,
    required this.settings,
    required this.studio,
    required this.versionName,
    required this.versionCode,
  });

  factory WarmUpInfo.fromMap(Map<dynamic, dynamic> m) {
    return WarmUpInfo(
      supported: m['supported'] == true,
      apiLevel: (m['apiLevel'] as num?)?.toInt() ?? 0,
      ramGb: (m['ramGb'] as num?)?.toDouble() ?? 0.0,
      ramMb: (m['ramMb'] as num?)?.toInt() ?? 0,
      chipset: m['chipset']?.toString() ?? 'Unknown',
      socLabel: m['socLabel']?.toString() ?? 'Unknown',
      gpuProfile: m['gpuProfile']?.toString() ?? 'OpenGL ES 3.0',
      coreModelsReady: m['coreModelsReady'] == true,
      capabilities: EngineCapabilities.fromMap((m['capabilities'] as Map?) ?? const {}),
      settings: AppSettingsModel.fromMap((m['settings'] as Map?) ?? const {}),
      studio: StudioSnapshot.fromMap((m['studio'] as Map?) ?? const {}),
      versionName: m['versionName']?.toString() ?? '0.13.0',
      versionCode: (m['versionCode'] as num?)?.toInt() ?? 17,
    );
  }
}

class SwapTelemetry {
  final double mlKitMs;
  final double arcFaceMs;
  final double swapMs;
  final double maskMs;
  final double restoreMs;
  final double blendMs;
  final double encodeMs;
  final double totalMs;
  final bool usedGpu;
  final String swapperId;
  final String executionMode;

  const SwapTelemetry({
    required this.mlKitMs,
    required this.arcFaceMs,
    required this.swapMs,
    required this.maskMs,
    required this.restoreMs,
    required this.blendMs,
    required this.encodeMs,
    required this.totalMs,
    required this.usedGpu,
    required this.swapperId,
    required this.executionMode,
  });

  factory SwapTelemetry.fromMap(Map<dynamic, dynamic> m) {
    return SwapTelemetry(
      mlKitMs: (m['mlKitMs'] as num?)?.toDouble() ?? 0.0,
      arcFaceMs: (m['arcFaceMs'] as num?)?.toDouble() ?? 0.0,
      swapMs: (m['swapMs'] ?? m['hifiMs'] as num?)?.toDouble() ?? 0.0,
      maskMs: (m['maskMs'] ?? m['bisenetMs'] as num?)?.toDouble() ?? 0.0,
      restoreMs: (m['restoreMs'] ?? m['gpenMs'] as num?)?.toDouble() ?? 0.0,
      blendMs: (m['blendMs'] as num?)?.toDouble() ?? 0.0,
      encodeMs: (m['encodeMs'] as num?)?.toDouble() ?? 0.0,
      totalMs: (m['totalMs'] as num?)?.toDouble() ?? 0.0,
      usedGpu: m['usedGpu'] == true,
      swapperId: m['swapperId']?.toString() ?? 'hififace',
      executionMode: m['executionMode']?.toString() ?? '',
    );
  }
}

class ModelCatalogEntry {
  final String id;
  final String title;
  final String subtitle;
  final String category;
  final String role;
  final String license;
  final String primaryFile;
  final bool installed;
  final String installedFile;
  final int installedBytes;
  final int expectedBytes;
  final int partialBytes;
  final bool downloading;
  final double progress;
  final int downloadedBytes;
  final int totalBytes;
  final int speedBps;
  final String status;
  final String error;

  const ModelCatalogEntry({
    required this.id,
    required this.title,
    required this.subtitle,
    required this.category,
    required this.role,
    required this.license,
    required this.primaryFile,
    required this.installed,
    required this.installedFile,
    required this.installedBytes,
    required this.expectedBytes,
    required this.partialBytes,
    required this.downloading,
    required this.progress,
    required this.downloadedBytes,
    required this.totalBytes,
    required this.speedBps,
    required this.status,
    required this.error,
  });

  factory ModelCatalogEntry.fromMap(Map<dynamic, dynamic> m) {
    return ModelCatalogEntry(
      id: m['id']?.toString() ?? '',
      title: m['title']?.toString() ?? '',
      subtitle: m['subtitle']?.toString() ?? '',
      category: m['category']?.toString() ?? 'swapper',
      role: m['role']?.toString() ?? 'optional',
      license: m['license']?.toString() ?? '',
      primaryFile: m['primaryFile']?.toString() ?? '',
      installed: m['installed'] == true,
      installedFile: m['installedFile']?.toString() ?? '',
      installedBytes: (m['installedBytes'] as num?)?.toInt() ?? 0,
      expectedBytes: (m['expectedBytes'] as num?)?.toInt() ?? 0,
      partialBytes: (m['partialBytes'] as num?)?.toInt() ?? 0,
      downloading: m['downloading'] == true,
      progress: (m['progress'] as num?)?.toDouble() ?? 0.0,
      downloadedBytes: (m['downloadedBytes'] as num?)?.toInt() ?? 0,
      totalBytes: (m['totalBytes'] as num?)?.toInt() ?? 0,
      speedBps: (m['speedBps'] as num?)?.toInt() ?? 0,
      status: m['status']?.toString() ?? 'missing',
      error: m['error']?.toString() ?? '',
    );
  }

  ModelCatalogEntry applyEvent(Map<dynamic, dynamic> ev) {
    final st = ev['status']?.toString() ?? status;
    final dl = (ev['downloadedBytes'] as num?)?.toInt() ?? downloadedBytes;
    final tot = (ev['totalBytes'] as num?)?.toInt() ?? totalBytes;
    final prog = (ev['progress'] as num?)?.toDouble() ?? progress;
    final spd = (ev['speedBps'] as num?)?.toInt() ?? 0;
    final err = ev['error']?.toString() ?? '';
    return ModelCatalogEntry(
      id: id,
      title: title,
      subtitle: subtitle,
      category: category,
      role: role,
      license: license,
      primaryFile: primaryFile,
      installed: st == 'installed' ? true : (st == 'missing' ? false : installed),
      installedFile: st == 'installed' ? primaryFile : (st == 'missing' ? '' : installedFile),
      installedBytes: st == 'installed' ? tot : (st == 'missing' ? 0 : installedBytes),
      expectedBytes: expectedBytes,
      partialBytes: partialBytes,
      downloading: st == 'downloading',
      progress: prog,
      downloadedBytes: dl,
      totalBytes: tot,
      speedBps: spd,
      status: st,
      error: err,
    );
  }
}

class ModelsSnapshot {
  final bool coreReady;
  final List<String> missingCore;
  final String mirrorUrl;
  final int totalInstalledBytes;
  final int previewCacheBytes;
  final List<ModelCatalogEntry> models;
  final EngineCapabilities capabilities;

  const ModelsSnapshot({
    required this.coreReady,
    this.missingCore = const [],
    required this.mirrorUrl,
    required this.totalInstalledBytes,
    this.previewCacheBytes = 0,
    required this.models,
    this.capabilities = const EngineCapabilities(),
  });

  factory ModelsSnapshot.fromMap(Map<dynamic, dynamic> m) {
    final list = (m['models'] as List<dynamic>? ?? const [])
        .map((e) => ModelCatalogEntry.fromMap(e as Map<dynamic, dynamic>))
        .toList();
    final missing = (m['missingCore'] as List<dynamic>? ?? const [])
        .map((e) => e.toString())
        .toList();
    return ModelsSnapshot(
      coreReady: m['coreReady'] == true,
      missingCore: missing,
      mirrorUrl: m['mirrorUrl']?.toString() ?? '',
      totalInstalledBytes: (m['totalInstalledBytes'] as num?)?.toInt() ?? 0,
      previewCacheBytes: (m['previewCacheBytes'] as num?)?.toInt() ?? 0,
      models: list,
      capabilities: EngineCapabilities.fromMap((m['capabilities'] as Map?) ?? const {}),
    );
  }
}

class ChangelogItem {
  final String version;
  final int build;
  final String date;
  final String title;
  final String notes;

  const ChangelogItem({
    required this.version,
    required this.build,
    required this.date,
    required this.title,
    required this.notes,
  });

  factory ChangelogItem.fromMap(Map<dynamic, dynamic> m) {
    return ChangelogItem(
      version: m['version']?.toString() ?? '',
      build: (m['build'] as num?)?.toInt() ?? 0,
      date: m['date']?.toString() ?? '',
      title: m['title']?.toString() ?? '',
      notes: m['notes']?.toString() ?? '',
    );
  }
}

class EngineBridge {
  static const MethodChannel _ch = MethodChannel('com.neroturbo.swap/engine');
  static const EventChannel _events = EventChannel('com.neroturbo.swap/model_events');
  static const EventChannel _videoEvents = EventChannel('com.neroturbo.swap/video_events');

  static Stream<Map<dynamic, dynamic>> modelEvents() =>
      _events.receiveBroadcastStream().map((e) => e as Map<dynamic, dynamic>);

  static Stream<Map<dynamic, dynamic>> videoEvents() =>
      _videoEvents.receiveBroadcastStream().map((e) => e as Map<dynamic, dynamic>);

  static Future<WarmUpInfo> warmUp() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('warmUp');
    return WarmUpInfo.fromMap(m ?? const {});
  }

  static Future<Map<dynamic, dynamic>> consumePendingLaunch() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('consumePendingLaunch');
    return m ?? const {};
  }

  static Future<AppSettingsModel> getSettings() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('getSettings');
    return AppSettingsModel.fromMap(m ?? const {});
  }

  static Future<AppSettingsModel> updateSettings(Map<String, dynamic> patch) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('updateSettings', patch);
    return AppSettingsModel.fromMap(m ?? const {});
  }

  static Future<int> clearPreviewCache() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('clearPreviewCache');
    return (m?['freedBytes'] as num?)?.toInt() ?? 0;
  }

  static Future<Color?> getDynamicSeedColor() async {
    final int? raw = await _ch.invokeMethod<int>('getDynamicSeedColor');
    if (raw == null) return null;
    return Color(raw);
  }

  static Future<Map<dynamic, dynamic>> pickAndAnalyzeImages(
    String role, {
    bool multiple = true,
    bool replace = false,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'pickAndAnalyzeImage',
      {'role': role, 'multiple': multiple, 'replace': replace},
    );
    return m ?? const {'cancelled': true};
  }

  static Future<Map<dynamic, dynamic>> pasteClipboardImage(String role) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('pasteClipboardImage', {'role': role});
    return m ?? const {'ok': false};
  }

  static Future<StudioSnapshot> removeItem(String role, int index) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'removeItem',
      {'role': role, 'index': index},
    );
    return StudioSnapshot.fromMap(m ?? const {});
  }

  static Future<StudioSnapshot> clearTarget([int index = -1]) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('clearTarget', {'index': index});
    return StudioSnapshot.fromMap(m ?? const {});
  }

  static Future<StudioSnapshot> undoClearTarget() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('undoClearTarget');
    return StudioSnapshot.fromMap(m ?? const {});
  }

  static Future<Map<dynamic, dynamic>> generate3UpSwapperGrid({
    required bool hdRestore,
    required bool keepOcclusion,
    required double identityBlend,
    required double skinMatch,
    required double relight,
    required double feather,
    required double antiMosaic,
    required double restoreStrength,
    double maskExpand = 0.0,
    double gazePreserve = 0.0,
    int? targetIndex,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'generate3UpSwapperGrid',
      {
        'hdRestore': hdRestore,
        'keepOcclusion': keepOcclusion,
        'identityBlend': identityBlend,
        'skinMatch': skinMatch,
        'relight': relight,
        'feather': feather,
        'antiMosaic': antiMosaic,
        'restoreStrength': restoreStrength,
        'maskExpand': maskExpand,
        'gazePreserve': gazePreserve,
        if (targetIndex != null) 'targetIndex': targetIndex,
      },
    );
    return m ?? const {'ok': false};
  }

  static Future<StudioSnapshot> selectTargetIndex(int index) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'selectTargetIndex',
      {'index': index},
    );
    return StudioSnapshot.fromMap(m ?? const {});
  }

  static Future<StudioSnapshot> selectFace(String role, int faceIndex, {int itemIndex = 0}) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'selectFace',
      {'role': role, 'index': faceIndex, 'itemIndex': itemIndex},
    );
    return StudioSnapshot.fromMap(m ?? const {});
  }

  static Future<StudioSnapshot> applyManualRescue(
    List<double> pointsNorm6,
    double yawHint,
  ) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'applyManualRescue',
      {'points': pointsNorm6, 'yawHint': yawHint},
    );
    return StudioSnapshot.fromMap(m ?? const {});
  }

  static Future<Map<dynamic, dynamic>> generate({
    required bool hdRestore,
    required bool keepOcclusion,
    required double identityBlend,
    required double skinMatch,
    required double relight,
    required double feather,
    required double antiMosaic,
    required double restoreStrength,
    required bool swapAllFaces,
    required bool upscale4x,
    double maskExpand = 0.0,
    double gazePreserve = 0.0,
    List<double> sourceWeights = const [],
    int? targetIndex,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'generate',
      {
        'hdRestore': hdRestore,
        'keepOcclusion': keepOcclusion,
        'identityBlend': identityBlend,
        'skinMatch': skinMatch,
        'relight': relight,
        'feather': feather,
        'antiMosaic': antiMosaic,
        'restoreStrength': restoreStrength,
        'swapAllFaces': swapAllFaces,
        'upscale4x': upscale4x,
        'maskExpand': maskExpand,
        'gazePreserve': gazePreserve,
        'sourceWeights': sourceWeights,
        if (targetIndex != null) 'targetIndex': targetIndex,
      },
    );
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> autoCrossSwap({
    required bool hdRestore,
    required bool keepOcclusion,
    required double identityBlend,
    required double skinMatch,
    required double relight,
    required double feather,
    required double antiMosaic,
    required double restoreStrength,
    double maskExpand = 0.0,
    double gazePreserve = 0.0,
    int? targetIndex,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'autoCrossSwap',
      {
        'hdRestore': hdRestore,
        'keepOcclusion': keepOcclusion,
        'identityBlend': identityBlend,
        'skinMatch': skinMatch,
        'relight': relight,
        'feather': feather,
        'antiMosaic': antiMosaic,
        'restoreStrength': restoreStrength,
        'maskExpand': maskExpand,
        'gazePreserve': gazePreserve,
        if (targetIndex != null) 'targetIndex': targetIndex,
      },
    );
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> chainTargetFromResult([int? targetIndex]) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'chainTargetFromResult',
      {if (targetIndex != null) 'targetIndex': targetIndex},
    );
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> applyStudioProGrade({
    required List<double> params,
    int? targetIndex,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'applyStudioProGrade',
      {
        'params': params,
        if (targetIndex != null) 'targetIndex': targetIndex,
      },
    );
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> applyStudioBrushStroke({
    required double cxNorm,
    required double cyNorm,
    required double radiusPx,
    required int mode,
    required double strength,
    int? targetIndex,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'applyStudioBrushStroke',
      {
        'cxNorm': cxNorm,
        'cyNorm': cyNorm,
        'radiusPx': radiusPx,
        'mode': mode,
        'strength': strength,
        if (targetIndex != null) 'targetIndex': targetIndex,
      },
    );
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> exportStudioArtifact({
    required String kind,
    int? targetIndex,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'exportStudioArtifact',
      {
        'kind': kind,
        if (targetIndex != null) 'targetIndex': targetIndex,
      },
    );
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> generateBatch({
    required String batchMode,
    required bool hdRestore,
    required bool keepOcclusion,
    required double identityBlend,
    required double skinMatch,
    required double relight,
    required double feather,
    required double antiMosaic,
    required double restoreStrength,
    required bool swapAllFaces,
    required bool upscale4x,
    double maskExpand = 0.0,
    double gazePreserve = 0.0,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'generateBatch',
      {
        'batchMode': batchMode,
        'hdRestore': hdRestore,
        'keepOcclusion': keepOcclusion,
        'identityBlend': identityBlend,
        'skinMatch': skinMatch,
        'relight': relight,
        'feather': feather,
        'antiMosaic': antiMosaic,
        'restoreStrength': restoreStrength,
        'swapAllFaces': swapAllFaces,
        'upscale4x': upscale4x,
        'maskExpand': maskExpand,
        'gazePreserve': gazePreserve,
      },
    );
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> saveFullRes({int? targetIndex, String? overridePath}) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'saveFullRes',
      {
        if (targetIndex != null) 'targetIndex': targetIndex,
        if (overridePath != null) 'overridePath': overridePath,
      },
    );
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> saveAllToGallery(String batchMode) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'saveAllToGallery',
      {'batchMode': batchMode},
    );
    return m ?? const {'ok': false};
  }

  static Future<StudioSnapshot> clearAll() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('clearAll');
    return StudioSnapshot.fromMap(m ?? const {});
  }

  static Future<ModelsSnapshot> getModelsStatus() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('getModelsStatus');
    return ModelsSnapshot.fromMap(m ?? const {});
  }

  static Future<void> startDownload(List<String> ids) async {
    await _ch.invokeMethod('startDownload', {'ids': ids});
  }

  static Future<Map<dynamic, dynamic>> downloadModelBundle(String packId) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('downloadModelBundle', {'packId': packId});
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> verifyModelIntegrity(String id) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('verifyModelIntegrity', {'id': id});
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> runModelBenchmark() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('runModelBenchmark');
    return m ?? const {'ok': false};
  }

  static Future<void> cancelDownload([String? id]) async {
    await _ch.invokeMethod('cancelDownload', {'id': id});
  }

  static Future<bool> deleteModel(String id) async {
    final ok = await _ch.invokeMethod<bool>('deleteModel', {'id': id});
    return ok == true;
  }

  static Future<void> setMirrorUrl(String url) async {
    await _ch.invokeMethod('setMirrorUrl', {'url': url});
  }

  static Future<Map<dynamic, dynamic>> importOnnxFile([String? slotId]) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'importOnnxFile',
      {'slotId': slotId},
    );
    return m ?? const {'cancelled': true};
  }

  static Future<Map<dynamic, dynamic>> getAboutInfo() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('getAboutInfo');
    return m ?? const {};
  }

  // --- Video Pro Editor + Swap ---
  static Future<Map<dynamic, dynamic>> pickVideo() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('pickVideo');
    return m ?? const {'cancelled': true};
  }

  static Future<Map<dynamic, dynamic>> clearVideo() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('clearVideo');
    return m ?? const {};
  }

  static Future<Map<dynamic, dynamic>> undoClearVideo() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('undoClearVideo');
    return m ?? const {};
  }

  static Future<Map<dynamic, dynamic>> addExtraVideoClip() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('addExtraVideoClip');
    return m ?? const {'cancelled': true};
  }

  static Future<Map<dynamic, dynamic>> clearExtraVideoClips() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('clearExtraVideoClips');
    return m ?? const {};
  }

  static Future<Map<dynamic, dynamic>> sendVideoFrameToStudio(int timeMs) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'sendVideoFrameToStudio',
      {'timeMs': timeMs},
    );
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> pickBgmAudio() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('pickBgmAudio');
    return m ?? const {'cancelled': true};
  }

  static Future<String?> extractVideoFrameThumb(int timeMs) async {
    return await _ch.invokeMethod<String>('extractVideoFrameThumb', {'timeMs': timeMs});
  }

  static Future<List<double>> getVideoWaveform([int bars = 96]) async {
    final raw = await _ch.invokeMethod<List<dynamic>>('getVideoWaveform', {'bars': bars});
    return (raw ?? const []).map((e) => (e as num).toDouble()).toList();
  }

  static Future<Map<dynamic, dynamic>> pickVideoSources({bool multiple = true, bool replace = false}) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'pickAndAnalyzeImage',
      {'role': 'video_source', 'multiple': multiple, 'replace': replace},
    );
    return m ?? const {'cancelled': true};
  }

  static Future<Map<dynamic, dynamic>> removeVideoSource(String id) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('removeVideoSource', {'id': id});
    return m ?? const {};
  }

  static Future<Map<dynamic, dynamic>> clearVideoSources() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('clearVideoSources');
    return m ?? const {};
  }

  static Future<void> setVideoRuntimeFlags({
    bool? livePreview,
    bool? showMetrics,
    bool? faceRecMetric,
  }) async {
    await _ch.invokeMethod('setVideoRuntimeFlags', {
      if (livePreview != null) 'livePreview': livePreview,
      if (showMetrics != null) 'showMetrics': showMetrics,
      if (faceRecMetric != null) 'faceRecMetric': faceRecMetric,
    });
  }

  static Future<Map<dynamic, dynamic>> getVideoStatus() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('getVideoStatus');
    return m ?? const {};
  }

  static Future<Map<dynamic, dynamic>> startVideoSwap({
    required String mode,
    required int keyframeInterval,
    required int maxResolution,
    required int fpsCap,
    required int trimStartMs,
    required int trimEndMs,
    required bool keepOcclusion,
    required bool hdRestore256,
    required bool livePreview,
    required bool showMetrics,
    required bool faceRecMetric,
    required bool keepPartialOnCancel,
    required double identityBlend,
    required double skinMatch,
    required double relight,
    required double feather,
    required double antiMosaic,
    bool editorOnlyNoSwap = false,
    bool previewSnippet2s = false,
    double speed = 1.0,
    String speedRampCurve = 'flat',
    String aspectRatio = 'orig',
    bool faceAutoZoom = false,
    bool blurredPad = true,
    int rotateDeg = 0,
    bool flipH = false,
    bool flipV = false,
    String cutSegmentsJson = '',
    int freezeAtMs = -1,
    int freezeHoldMs = 0,
    String dualFaceMode = 'single',
    String morphCurve = 'linear',
    bool splitScreenBeforeAfter = false,
    String exportFormat = 'mp4',
    double maskExpand = 0.0,
    bool opticalFlowTracking = true,
    bool temporalOccReuse = true,
    bool fast4TapShader = true,
    List<double> gradeParams = const [],
    double vhsRetro = 0.0,
    double halation = 0.0,
    double glitchFx = 0.0,
    double kenBurnsZoom = 0.0,
    String playbackMode = 'normal',
    String captionText = '',
    String captionPosition = 'bottom',
    bool watermarkEnabled = false,
    bool privacyBlurBystanders = false,
    bool portraitBokeh = false,
    double bokehStrength = 0.65,
    bool identityReLock = true,
    double origAudioVol = 1.0,
    String? bgmUri,
    double bgmVol = 0.35,
    bool autoDucking = true,
    double eqBass = 0.0,
    double eqMid = 0.0,
    double eqTreble = 0.0,
    String voiceFx = 'none',
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'startVideoSwap',
      {
        'mode': mode,
        'keyframeInterval': keyframeInterval,
        'maxResolution': maxResolution,
        'fpsCap': fpsCap,
        'trimStartMs': trimStartMs,
        'trimEndMs': trimEndMs,
        'keepOcclusion': keepOcclusion,
        'hdRestore256': hdRestore256,
        'livePreview': livePreview,
        'showMetrics': showMetrics,
        'faceRecMetric': faceRecMetric,
        'keepPartialOnCancel': keepPartialOnCancel,
        'identityBlend': identityBlend,
        'skinMatch': skinMatch,
        'relight': relight,
        'feather': feather,
        'antiMosaic': antiMosaic,
        'editorOnlyNoSwap': editorOnlyNoSwap,
        'previewSnippet2s': previewSnippet2s,
        'speed': speed,
        'speedRampCurve': speedRampCurve,
        'aspectRatio': aspectRatio,
        'faceAutoZoom': faceAutoZoom,
        'blurredPad': blurredPad,
        'rotateDeg': rotateDeg,
        'flipH': flipH,
        'flipV': flipV,
        'cutSegmentsJson': cutSegmentsJson,
        'freezeAtMs': freezeAtMs,
        'freezeHoldMs': freezeHoldMs,
        'dualFaceMode': dualFaceMode,
        'morphCurve': morphCurve,
        'splitScreenBeforeAfter': splitScreenBeforeAfter,
        'exportFormat': exportFormat,
        'maskExpand': maskExpand,
        'opticalFlowTracking': opticalFlowTracking,
        'temporalOccReuse': temporalOccReuse,
        'fast4TapShader': fast4TapShader,
        'gradeParams': gradeParams,
        'vhsRetro': vhsRetro,
        'halation': halation,
        'glitchFx': glitchFx,
        'kenBurnsZoom': kenBurnsZoom,
        'playbackMode': playbackMode,
        'captionText': captionText,
        'captionPosition': captionPosition,
        'watermarkEnabled': watermarkEnabled,
        'privacyBlurBystanders': privacyBlurBystanders,
        'portraitBokeh': portraitBokeh,
        'bokehStrength': bokehStrength,
        'identityReLock': identityReLock,
        'origAudioVol': origAudioVol,
        if (bgmUri != null) 'bgmUri': bgmUri,
        'bgmVol': bgmVol,
        'autoDucking': autoDucking,
        'eqBass': eqBass,
        'eqMid': eqMid,
        'eqTreble': eqTreble,
        'voiceFx': voiceFx,
      },
    );
    return m ?? const {'ok': false};
  }

  static Future<void> cancelVideoSwap() async {
    await _ch.invokeMethod('cancelVideoSwap');
  }

  static Future<Map<dynamic, dynamic>> saveVideoToGallery() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('saveVideoToGallery');
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> playOutputVideo() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('playOutputVideo');
    return m ?? const {'ok': false};
  }

  // --- App-Only Gallery Vault + Folders/Security/PDF/AES ---
  static Future<({List<VaultItemModel> items, int totalBytes})> getVaultItems() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('getVaultItems');
    final list = (m?['items'] as List<dynamic>? ?? const [])
        .map((e) => VaultItemModel.fromMap(e as Map<dynamic, dynamic>))
        .toList();
    final bytes = (m?['totalBytes'] as num?)?.toInt() ?? 0;
    return (items: list, totalBytes: bytes);
  }

  static Future<bool> setVaultFavorite(String id, bool favorite) async {
    return (await _ch.invokeMethod<bool>('setVaultFavorite', {'id': id, 'favorite': favorite})) == true;
  }

  static Future<bool> moveVaultFolder(String id, String folder) async {
    return (await _ch.invokeMethod<bool>('moveVaultFolder', {'id': id, 'folder': folder})) == true;
  }

  static Future<bool> renameVaultItem(String id, {String? title, String? tags}) async {
    return (await _ch.invokeMethod<bool>('renameVaultItem', {'id': id, 'title': title, 'tags': tags})) == true;
  }

  static Future<bool> setVaultTrashed(String id, bool trashed) async {
    return (await _ch.invokeMethod<bool>('setVaultTrashed', {'id': id, 'trashed': trashed})) == true;
  }

  static Future<int> emptyVaultTrash() async {
    return (await _ch.invokeMethod<int>('emptyVaultTrash')) ?? 0;
  }

  static Future<Map<dynamic, dynamic>> exportVaultPdfLookbook() async {
    return (await _ch.invokeMethod<Map<dynamic, dynamic>>('exportVaultPdfLookbook')) ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> exportEncryptedVault(String passphrase) async {
    return (await _ch.invokeMethod<Map<dynamic, dynamic>>('exportEncryptedVault', {'passphrase': passphrase})) ??
        const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> importEncryptedVault(String passphrase) async {
    return (await _ch.invokeMethod<Map<dynamic, dynamic>>('importEncryptedVault', {'passphrase': passphrase})) ??
        const {'ok': false};
  }

  static Future<bool> setVaultPin(String pin) async {
    return (await _ch.invokeMethod<bool>('setVaultPin', {'pin': pin})) == true;
  }

  static Future<bool> verifyVaultPin(String pin) async {
    return (await _ch.invokeMethod<bool>('verifyVaultPin', {'pin': pin})) == true;
  }

  static Future<Map<dynamic, dynamic>> authenticateBiometric() async {
    return (await _ch.invokeMethod<Map<dynamic, dynamic>>('authenticateBiometric')) ?? const {'ok': false};
  }

  static Future<bool> deleteVaultItem(String id) async {
    final ok = await _ch.invokeMethod<bool>('deleteVaultItem', {'id': id});
    return ok == true;
  }

  static Future<int> clearVault() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('clearVault');
    return (m?['freedBytes'] as num?)?.toInt() ?? 0;
  }

  static Future<Map<dynamic, dynamic>> exportVaultToGallery(String id) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('exportVaultToGallery', {'id': id});
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> playVaultVideo(String id) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('playVaultVideo', {'id': id});
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> shareVaultItem(String id) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('shareVaultItem', {'id': id});
    return m ?? const {'ok': false};
  }

  static Future<StudioSnapshot?> sendVaultPhotoToStudio(String id) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('sendVaultPhotoToStudio', {'id': id});
    if (m?['ok'] == true && m?['snapshot'] is Map) {
      return StudioSnapshot.fromMap(m!['snapshot'] as Map);
    }
    return null;
  }

  static Future<Map<dynamic, dynamic>> sendVaultVideoToEditor(String id) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('sendVaultVideoToEditor', {'id': id});
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> exportVaultZip(List<String> ids) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('exportVaultZip', {'ids': ids});
    return m ?? const {'ok': false};
  }

  // --- Studio Upgrades: Enhance-Only, Personas, Group Face Assignment & Share ---
  static Future<Map<dynamic, dynamic>> enhanceActiveTarget({
    required double restoreStrength,
    required bool upscale4x,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>(
      'enhanceActiveTarget',
      {'restoreStrength': restoreStrength, 'upscale4x': upscale4x},
    );
    return m ?? const {'ok': false};
  }

  static Future<List<FacePersonaModel>> listPersonas() async {
    final list = await _ch.invokeMethod<List<dynamic>>('listPersonas');
    return (list ?? const [])
        .map((e) => FacePersonaModel.fromMap(e as Map<dynamic, dynamic>))
        .toList();
  }

  static Future<Map<dynamic, dynamic>> savePersona(String name) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('savePersona', {'name': name});
    return m ?? const {'ok': false};
  }

  static Future<StudioSnapshot> applyPersona(String? id) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('applyPersona', {'id': id});
    return StudioSnapshot.fromMap(m ?? const {});
  }

  static Future<bool> deletePersona(String id) async {
    final ok = await _ch.invokeMethod<bool>('deletePersona', {'id': id});
    return ok == true;
  }

  static Future<StudioSnapshot> assignFacePersona({
    required int targetIndex,
    required int faceIndex,
    String? personaId,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('assignFacePersona', {
      'targetIndex': targetIndex,
      'faceIndex': faceIndex,
      'personaId': personaId,
    });
    return StudioSnapshot.fromMap(m ?? const {});
  }

  static Future<Map<dynamic, dynamic>> shareStudioResult({
    required int targetIndex,
    String mode = 'card',
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('shareStudioResult', {
      'targetIndex': targetIndex,
      'mode': mode,
    });
    return m ?? const {'ok': false};
  }

  static Future<Map<dynamic, dynamic>> getDebugLogs() async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('getDebugLogs');
    return m ?? const {'logs': '', 'sizeBytes': 0, 'enabled': false};
  }

  static Future<bool> clearDebugLogs() async {
    return (await _ch.invokeMethod<bool>('clearDebugLogs')) == true;
  }

  static Future<Map<dynamic, dynamic>> exportBugReport({
    required String category,
    required String description,
    required bool includeLogs,
    String? email,
  }) async {
    final m = await _ch.invokeMethod<Map<dynamic, dynamic>>('exportBugReport', {
      'category': category,
      'description': description,
      'includeLogs': includeLogs,
      if (email != null) 'email': email,
    });
    return m ?? const {'ok': false};
  }
}
