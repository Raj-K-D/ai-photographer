import 'package:ai_photographer/core/bridge/camera_bridge.g.dart';
import 'package:ai_photographer/features/camera/application/camera_controller.dart';
import 'package:ai_photographer/features/camera/presentation/camera_screen.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mocktail/mocktail.dart';

class _MockCameraHostApi extends Mock implements CameraHostApi {}

void main() {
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
  });

  testWidgets('CameraScreen shows mood, HDR, and Phase 1 capability pill', (tester) async {
    final host = _MockCameraHostApi();
    when(() => host.initialize(any(), any())).thenAnswer((_) async => 1);
    when(() => host.bindCamera(any())).thenAnswer(
      (_) async => CameraCapabilitiesDto(
        lens: BridgeLensDirection.back,
        hardwareLevel: BridgeCameraHardwareLevel.limited,
        processingSystem: BridgeProcessingSystem.standard,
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
        featureSummary: 'GLES 3.2 · 5600MB · LUT 17³',
      ),
    );
    when(() => host.setLookPreferences(any())).thenAnswer((_) async {});

    await tester.pumpWidget(
      ProviderScope(
        overrides: [cameraHostApiProvider.overrideWithValue(host)],
        child: const MaterialApp(home: CameraScreen()),
      ),
    );
    await tester.pumpAndSettle();

    expect(find.textContaining('STANDARD · FULL'), findsOneWidget);
    expect(find.text('AI'), findsOneWidget);
    expect(find.text('Auto'), findsWidgets);
    expect(find.text('Natural'), findsOneWidget);
    expect(find.text('Studio'), findsOneWidget);
    expect(find.text('Cozy'), findsOneWidget);
    expect(find.text('B&W'), findsOneWidget);
    expect(find.textContaining('HDR'), findsOneWidget);
  });
}
