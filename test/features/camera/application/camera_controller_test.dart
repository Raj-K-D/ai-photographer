import 'dart:async';

import 'package:ai_photographer/core/bridge/camera_bridge.g.dart';
import 'package:ai_photographer/features/camera/application/camera_controller.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mocktail/mocktail.dart';

class _MockCameraHostApi extends Mock implements CameraHostApi {}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  setUpAll(() {
    registerFallbackValue(BridgeLensDirection.back);
    registerFallbackValue(
      LookPreferencesDto(
        mood: BridgeMood.auto,
        hdrMode: BridgeHdrMode.auto,
        portraitBokehOptIn: false,
        rawPreviewBypass: false,
      ),
    );
    registerFallbackValue(
      CaptureEditDto(
        photoId: 'IMG_1',
        mood: BridgeMood.natural,
        exposureOffset: 0,
        contrastOffset: 0,
        saturationOffset: 0,
        warmthOffset: 0,
      ),
    );
  });

  CameraCapabilitiesDto fakeCaps({
    BridgeLensDirection lens = BridgeLensDirection.back,
    BridgeProcessingSystem sys = BridgeProcessingSystem.standard,
  }) =>
      CameraCapabilitiesDto(
        lens: lens,
        hardwareLevel: BridgeCameraHardwareLevel.limited,
        processingSystem: sys,
        qualityMode: BridgeRuntimeQualityMode.full,
        score: 52,
        minZoomRatio: 1.0,
        maxZoomRatio: 4.0,
        minEvStops: -2.0,
        maxEvStops: 2.0,
        evStep: 0.1,
        supportsRawSensor: false,
        isZslSupported: false,
        supportsOis: false,
        supportsRgba16fFbo: false,
        supports32CubeLut: false,
        supportsLiveBloom: false,
        supportsEnhancedSeg: false,
        supportsAdvancedHdr: false,
        supportsConcurrentAnalysis: true,
        featureSummary: 'GLES 3.2 · 5572MB · LUT 17³',
      );

  test('initialize binds camera, sets textureId and capabilities', () async {
    final host = _MockCameraHostApi();
    when(() => host.initialize(any(), any())).thenAnswer((_) async => 7);
    when(() => host.bindCamera(any())).thenAnswer((_) async => fakeCaps());
    when(() => host.setLookPreferences(any())).thenAnswer((_) async {});

    final controller = CameraController(host);
    await controller.initialize(1080, 1440);

    expect(controller.state.textureId, 7);
    expect(controller.state.capabilities?.processingSystem, BridgeProcessingSystem.standard);
    expect(controller.state.lifecycle, BridgeCameraLifecycleState.ready);
  });

  test('capturePhoto prevents duplicate in-flight calls and reprocessPhoto updates item', () async {
    final host = _MockCameraHostApi();
    final completer = Completer<CaptureResultDto>();
    when(() => host.capturePhoto()).thenAnswer((_) => completer.future);
    when(() => host.reprocessPhoto(any())).thenAnswer(
      (_) async => CaptureResultDto(
        photoId: 'IMG_1',
        processedPath: '/photos/IMG_1.jpg',
        originalPath: '/originals/IMG_1_orig.jpg',
        width: 4000,
        height: 3000,
        hdrUsed: false,
        moodApplied: BridgeMood.bw,
        systemUsed: BridgeProcessingSystem.standard,
        qualityModeUsed: BridgeRuntimeQualityMode.full,
      ),
    );

    final controller = CameraController(host);
    final f1 = controller.capturePhoto();
    final f2 = controller.capturePhoto();

    completer.complete(
      CaptureResultDto(
        photoId: 'IMG_1',
        processedPath: '/photos/IMG_1.jpg',
        originalPath: '/originals/IMG_1_orig.jpg',
        width: 4000,
        height: 3000,
        hdrUsed: false,
        moodApplied: BridgeMood.natural,
        systemUsed: BridgeProcessingSystem.standard,
        qualityModeUsed: BridgeRuntimeQualityMode.full,
      ),
    );
    await Future.wait([f1, f2]);

    verify(() => host.capturePhoto()).called(1);
    expect(controller.state.captures.length, 1);
    expect(controller.state.captures.first.originalPath, '/originals/IMG_1_orig.jpg');

    await controller.reprocessPhoto(
      CaptureEditDto(
        photoId: 'IMG_1',
        mood: BridgeMood.bw,
        exposureOffset: 0.1,
        contrastOffset: 0.1,
        saturationOffset: 0,
        warmthOffset: 0,
      ),
    );
    expect(controller.state.captures.first.moodApplied, BridgeMood.bw);
    expect(controller.state.captures.first.originalPath, '/originals/IMG_1_orig.jpg');
  });

  test('setMood, setHdrMode, toggleRawPreviewBypass, and switchLens forward preferences', () async {
    final host = _MockCameraHostApi();
    when(() => host.setLookPreferences(any())).thenAnswer((_) async {});
    when(() => host.switchLens(any())).thenAnswer(
      (_) async => fakeCaps(lens: BridgeLensDirection.front),
    );

    final controller = CameraController(host);
    await controller.setMood(BridgeMood.cozy);
    await controller.setHdrMode(BridgeHdrMode.on);
    await controller.toggleRawPreviewBypass();
    await controller.switchLens();

    expect(controller.state.prefs.mood, BridgeMood.cozy);
    expect(controller.state.prefs.hdrMode, BridgeHdrMode.on);
    expect(controller.state.prefs.rawPreviewBypass, isTrue);
    expect(controller.state.lens, BridgeLensDirection.front);
    verify(() => host.setLookPreferences(any())).called(3);
  });
}
