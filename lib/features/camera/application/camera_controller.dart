import 'dart:io';

import 'package:ai_photographer/core/bridge/camera_bridge.g.dart';
import 'package:flutter/painting.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

final cameraHostApiProvider = Provider<CameraHostApi>((_) => CameraHostApi());

final cameraControllerProvider =
    StateNotifierProvider<CameraController, CameraState>((ref) {
      final controller = CameraController(ref.watch(cameraHostApiProvider));
      CameraTelemetryApi.setUp(controller);
      return controller;
    });

class CameraState {
  const CameraState({
    this.textureId,
    this.lens = BridgeLensDirection.back,
    this.lifecycle = BridgeCameraLifecycleState.idle,
    this.capabilities,
    this.metrics,
    this.aiTelemetry,
    this.prefs = const LookPrefs(),
    this.captures = const [],
    this.isCapturing = false,
    this.errorMessage,
  });

  final int? textureId;
  final BridgeLensDirection lens;
  final BridgeCameraLifecycleState lifecycle;
  final CameraCapabilitiesDto? capabilities;
  final PipelineMetricsDto? metrics;
  final AiTelemetryDto? aiTelemetry;
  final LookPrefs prefs;
  final List<CaptureResultDto> captures;
  final bool isCapturing;
  final String? errorMessage;

  CameraState copyWith({
    int? textureId,
    BridgeLensDirection? lens,
    BridgeCameraLifecycleState? lifecycle,
    CameraCapabilitiesDto? capabilities,
    PipelineMetricsDto? metrics,
    AiTelemetryDto? aiTelemetry,
    LookPrefs? prefs,
    List<CaptureResultDto>? captures,
    bool? isCapturing,
    String? errorMessage,
  }) => CameraState(
    textureId: textureId ?? this.textureId,
    lens: lens ?? this.lens,
    lifecycle: lifecycle ?? this.lifecycle,
    capabilities: capabilities ?? this.capabilities,
    metrics: metrics ?? this.metrics,
    aiTelemetry: aiTelemetry ?? this.aiTelemetry,
    prefs: prefs ?? this.prefs,
    captures: captures ?? this.captures,
    isCapturing: isCapturing ?? this.isCapturing,
    errorMessage: errorMessage,
  );
}

class LookPrefs {
  const LookPrefs({
    this.mood = BridgeMood.auto,
    this.hdrMode = BridgeHdrMode.auto,
    this.portraitBokehOptIn = false,
    this.rawPreviewBypass = false,
  });

  final BridgeMood mood;
  final BridgeHdrMode hdrMode;
  final bool portraitBokehOptIn;
  final bool rawPreviewBypass;

  LookPreferencesDto toDto() => LookPreferencesDto(
    mood: mood,
    hdrMode: hdrMode,
    portraitBokehOptIn: portraitBokehOptIn,
    rawPreviewBypass: rawPreviewBypass,
  );

  LookPrefs copyWith({
    BridgeMood? mood,
    BridgeHdrMode? hdrMode,
    bool? portraitBokehOptIn,
    bool? rawPreviewBypass,
  }) => LookPrefs(
    mood: mood ?? this.mood,
    hdrMode: hdrMode ?? this.hdrMode,
    portraitBokehOptIn: portraitBokehOptIn ?? this.portraitBokehOptIn,
    rawPreviewBypass: rawPreviewBypass ?? this.rawPreviewBypass,
  );
}

class CameraController extends StateNotifier<CameraState>
    implements CameraTelemetryApi {
  CameraController(this._host) : super(const CameraState());

  final CameraHostApi _host;

  Future<void> initialize(int width, int height) async {
    state = state.copyWith(lifecycle: BridgeCameraLifecycleState.initializing);
    try {
      final texId = await _host.initialize(width, height);
      final caps = await _host.bindCamera(state.lens);
      await _host.setLookPreferences(state.prefs.toDto());
      state = state.copyWith(
        textureId: texId,
        capabilities: caps,
        lifecycle: BridgeCameraLifecycleState.ready,
      );
    } catch (e) {
      state = state.copyWith(
        lifecycle: BridgeCameraLifecycleState.error,
        errorMessage: e.toString(),
      );
    }
  }

  Future<void> capturePhoto() async {
    if (state.isCapturing) return;
    state = state.copyWith(isCapturing: true);
    try {
      final result = await _host.capturePhoto();
      state = state.copyWith(
        captures: [result, ...state.captures],
        isCapturing: false,
      );
    } catch (e) {
      state = state.copyWith(isCapturing: false, errorMessage: e.toString());
    }
  }

  Future<void> switchLens() async {
    final next = state.lens == BridgeLensDirection.back
        ? BridgeLensDirection.front
        : BridgeLensDirection.back;
    final caps = await _host.switchLens(next);
    state = state.copyWith(lens: next, capabilities: caps);
  }

  Future<void> setMood(BridgeMood mood) async {
    final next = state.prefs.copyWith(mood: mood);
    state = state.copyWith(prefs: next);
    await _host.setLookPreferences(next.toDto());
  }

  Future<void> setHdrMode(BridgeHdrMode mode) async {
    final next = state.prefs.copyWith(hdrMode: mode);
    state = state.copyWith(prefs: next);
    await _host.setLookPreferences(next.toDto());
  }

  Future<void> toggleRawPreviewBypass() async {
    final next = state.prefs.copyWith(rawPreviewBypass: !state.prefs.rawPreviewBypass);
    state = state.copyWith(prefs: next);
    await _host.setLookPreferences(next.toDto());
  }

  Future<void> reprocessPhoto(CaptureEditDto edit) async {
    final updated = await _host.reprocessPhoto(edit);
    PaintingBinding.instance.imageCache.evict(FileImage(File(updated.processedPath)));
    final nextCaptures = [
      for (final c in state.captures)
        if (c.photoId == updated.photoId) updated else c,
    ];
    state = state.copyWith(captures: nextCaptures);
  }

  Future<void> setFocusPoint(double nx, double ny) => _host.setFocusPoint(nx, ny);

  Future<void> setZoom(double ratio) => _host.setZoom(ratio);

  @override
  void onAiTelemetry(AiTelemetryDto telemetry) {
    state = state.copyWith(aiTelemetry: telemetry);
  }

  @override
  void onCameraError(CameraErrorDto error) {
    state = state.copyWith(errorMessage: '${error.code}: ${error.message}');
  }

  @override
  void onCameraStateChanged(BridgeCameraLifecycleState state) {
    this.state = this.state.copyWith(lifecycle: state);
  }

  @override
  void onCapabilitiesUpdated(CameraCapabilitiesDto capabilities) {
    state = state.copyWith(capabilities: capabilities);
  }

  @override
  void onPipelineMetrics(PipelineMetricsDto metrics) {
    state = state.copyWith(metrics: metrics);
  }
}
