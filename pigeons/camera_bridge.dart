import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartPackageName: 'ai_photographer',
    dartOut: 'lib/core/bridge/camera_bridge.g.dart',
    kotlinOut:
        'android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/bridge/CameraBridge.g.kt',
    kotlinOptions: KotlinOptions(
      package: 'com.aiphotographer.ai_photographer.camera_engine.bridge',
    ),
  ),
)
enum BridgeProcessingSystem { standard, advanced }

enum BridgeRuntimeQualityMode { full, balanced, conservative, safe }

enum BridgeLensDirection { back, front }

enum BridgeCameraHardwareLevel { legacy, limited, full, level3, external, unknown }

enum BridgeThermalTier { nominal, moderate, severe, critical }

enum BridgeMood { auto, natural, studio, cozy, bw }

enum BridgeHdrMode { auto, on, off }

enum BridgeCameraLifecycleState {
  idle,
  initializing,
  ready,
  capturing,
  paused,
  disposed,
  error,
}

class LookPreferencesDto {
  LookPreferencesDto({
    required this.mood,
    required this.hdrMode,
    required this.portraitBokehOptIn,
    required this.rawPreviewBypass,
  });

  BridgeMood mood;
  BridgeHdrMode hdrMode;
  bool portraitBokehOptIn;
  bool rawPreviewBypass;
}

class CameraCapabilitiesDto {
  CameraCapabilitiesDto({
    required this.lens,
    required this.hardwareLevel,
    required this.processingSystem,
    required this.qualityMode,
    required this.score,
    required this.minZoomRatio,
    required this.maxZoomRatio,
    required this.minEvStops,
    required this.maxEvStops,
    required this.evStep,
    required this.supportsRawSensor,
    required this.isZslSupported,
    required this.supportsOis,
    required this.supportsRgba16fFbo,
    required this.supports32CubeLut,
    required this.supportsLiveBloom,
    required this.supportsEnhancedSeg,
    required this.supportsAdvancedHdr,
    required this.supportsConcurrentAnalysis,
    required this.featureSummary,
  });

  BridgeLensDirection lens;
  BridgeCameraHardwareLevel hardwareLevel;
  BridgeProcessingSystem processingSystem;
  BridgeRuntimeQualityMode qualityMode;
  int score;
  double minZoomRatio;
  double maxZoomRatio;
  double minEvStops;
  double maxEvStops;
  double evStep;
  bool supportsRawSensor;
  bool isZslSupported;
  bool supportsOis;
  bool supportsRgba16fFbo;
  bool supports32CubeLut;
  bool supportsLiveBloom;
  bool supportsEnhancedSeg;
  bool supportsAdvancedHdr;
  bool supportsConcurrentAnalysis;
  String featureSummary;
}

class PipelineMetricsDto {
  PipelineMetricsDto({
    required this.previewFps,
    required this.analysisFps,
    required this.targetAnalysisFps,
    required this.aiLatencyMs,
    required this.gpuFrameMs,
    required this.availableRamMb,
    required this.thermalTier,
    required this.qualityMode,
    required this.framesDropped,
  });

  double previewFps;
  double analysisFps;
  int targetAnalysisFps;
  double aiLatencyMs;
  double gpuFrameMs;
  int availableRamMb;
  BridgeThermalTier thermalTier;
  BridgeRuntimeQualityMode qualityMode;
  int framesDropped;
}

class AiTelemetryDto {
  AiTelemetryDto({
    required this.sceneLabel,
    required this.moodApplied,
    required this.hdrRecommended,
    required this.evBiasStops,
    required this.avgLuma,
  });

  String sceneLabel;
  BridgeMood moodApplied;
  bool hdrRecommended;
  double evBiasStops;
  double avgLuma;
}

class CaptureResultDto {
  CaptureResultDto({
    required this.photoId,
    required this.processedPath,
    required this.originalPath,
    required this.width,
    required this.height,
    required this.hdrUsed,
    required this.moodApplied,
    required this.systemUsed,
    required this.qualityModeUsed,
  });

  String photoId;
  String processedPath;
  String originalPath;
  int width;
  int height;
  bool hdrUsed;
  BridgeMood moodApplied;
  BridgeProcessingSystem systemUsed;
  BridgeRuntimeQualityMode qualityModeUsed;
}

class CaptureEditDto {
  CaptureEditDto({
    required this.photoId,
    required this.mood,
    required this.exposureOffset,
    required this.contrastOffset,
    required this.saturationOffset,
    required this.warmthOffset,
  });

  String photoId;
  BridgeMood mood;
  double exposureOffset;
  double contrastOffset;
  double saturationOffset;
  double warmthOffset;
}

class CameraErrorDto {
  CameraErrorDto({
    required this.code,
    required this.message,
    required this.recoverable,
  });

  String code;
  String message;
  bool recoverable;
}

@HostApi()
abstract class CameraHostApi {
  @async
  int initialize(int previewWidth, int previewHeight);

  @async
  CameraCapabilitiesDto bindCamera(BridgeLensDirection lens);

  @async
  void disposeCamera();

  @async
  CaptureResultDto capturePhoto();

  @async
  CaptureResultDto reprocessPhoto(CaptureEditDto edit);

  @async
  CameraCapabilitiesDto switchLens(BridgeLensDirection lens);

  void setZoom(double ratio);

  void setExposureBias(double evStops);

  void setFocusPoint(double nx, double ny);

  void setLookPreferences(LookPreferencesDto prefs);
}

@FlutterApi()
abstract class CameraTelemetryApi {
  void onCameraStateChanged(BridgeCameraLifecycleState state);

  void onCapabilitiesUpdated(CameraCapabilitiesDto capabilities);

  void onPipelineMetrics(PipelineMetricsDto metrics);

  void onAiTelemetry(AiTelemetryDto telemetry);

  void onCameraError(CameraErrorDto error);
}
