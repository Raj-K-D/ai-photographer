import 'package:ai_photographer/core/bridge/camera_bridge.g.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('LookPreferencesDto preserves AI Auto and Auto HDR defaults', () {
    final prefs = LookPreferencesDto(
      mood: BridgeMood.auto,
      hdrMode: BridgeHdrMode.auto,
      portraitBokehOptIn: false,
      rawPreviewBypass: false,
    );

    expect(prefs.mood, BridgeMood.auto);
    expect(prefs.hdrMode, BridgeHdrMode.auto);
    expect(prefs.portraitBokehOptIn, isFalse);
    expect(prefs.rawPreviewBypass, isFalse);
  });

  test('Bridge enums cover both systems and all 4 runtime quality modes', () {
    expect(
      BridgeProcessingSystem.values,
      containsAll([BridgeProcessingSystem.standard, BridgeProcessingSystem.advanced]),
    );
    expect(
      BridgeRuntimeQualityMode.values,
      containsAll([
        BridgeRuntimeQualityMode.full,
        BridgeRuntimeQualityMode.balanced,
        BridgeRuntimeQualityMode.conservative,
        BridgeRuntimeQualityMode.safe,
      ]),
    );
  });
}
