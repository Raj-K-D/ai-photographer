# Ai-Photographer Phase 0 & Phase 1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the clean Flutter + Kotlin CameraX/GLES3 app foundation and Phase 1 Two-System Architecture (`STANDARD` vs `ADVANCED`) in `e:\ai photographer`, verified with automated tests and on the connected Samsung Galaxy M31 (`SM_M315F`, Android 12 / SDK 31).

**Architecture:** Three independent layers under `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/`: Layer 1 (`AiBrainCoordinator` + `DecisionEngine`) shared identically across both systems; Layer 2 (`DeviceCapabilityManager`, `DevicePerformanceTierSelector`, `RuntimePerformanceManager`, `ProcessingProfileFactory`) driving hardware probing and `FULL/BALANCED/CONSERVATIVE/SAFE` adaptation; Layer 3 (`CameraSessionController`, `Gles3ShaderRenderer`, `OffscreenCaptureProcessor`, `PrivateOriginalStore`) preserving CameraX and untouched originals. Flutter uses `flutter_riverpod`, `go_router`, `permission_handler`, `path_provider`, `shared_preferences`, and `pigeon` so boilerplate stays minimal.

**Tech Stack:** Flutter `3.29.3` (Dart `3.7.2`), `flutter_riverpod`, `go_router`, `permission_handler`, `path_provider`, `shared_preferences`, `pigeon`, `mocktail`, Android Kotlin (Java 17, `minSdk 26`, `compileSdk 35`, `targetSdk 35`), CameraX `1.4.2`, `androidx.exifinterface`, Android SDK `EGL14`/`GLES30`, `JUnit 4`.

**Spec:** [2026-12-16-ai-photographer-phase0-phase1-design.md](file:///e:/ai%20photographer/docs/superpowers/specs/2026-12-16-ai-photographer-phase0-phase1-design.md)

## Global Constraints

- Keep the codebase simple and short: prefer standard library and existing packages (`CameraX`, `ExifInterface`, `Pigeon`, `Riverpod`, `go_router`, `permission_handler`, `shared_preferences`, `path_provider`).
- Preserve CameraX `Preview` + `ImageCapture` + `ImageAnalysis` architecture (no Camera2 raw-YUV rewrite; include `LEGACY` 2-stream fallback if concurrent 3-stream binding fails).
- Never classify devices by chipset name, renderer string, marketing specs, or Camera2 `hardwareLevel` alone.
- Never assume an `ADVANCED` device supports every advanced feature; maintain independent `FeatureCapabilityFlags`.
- Single shared `DecisionEngine` + `AiBrainCoordinator` for both `STANDARD` and `ADVANCED`.
- Never overwrite original photographs; preserve untouched original files before/alongside processed output.
- Never assume unsupported GPU formats (`RGBA16F` used only when `GL_FRAMEBUFFER_COMPLETE` is verified).
- Do NOT implement Phase A (Tone × Color / LUTs / skin-tone protection) or Phase B/C/D/HDR heavy shaders until Phase 1 is verified on tests and Galaxy M31.

## Review Focus

1. **Non-finite (`NaN`/`Infinity`) or zero cold-start telemetry**: `DeviceCapabilityManager` and `RuntimePerformanceManager` must ignore non-finite values and treat `0.0` cold-start FPS/latency as "unmeasured" rather than falsely downgrading to `SAFE`.
2. **Failed headless EGL probe**: `DeviceCapabilityManager.probeOrGetGpuCapabilities()` must never cache `"unknown"` fallback snapshots when `EGL14` setup fails so a later live GL context can probe cleanly.
3. **Metric jitter oscillation**: `DeviceCapabilityManager.deriveFeatureFlags()` must NOT use instantaneous latency cutoffs that flicker flags at 1 Hz; `RuntimePerformanceManager` owns dynamic stepping with 3-window hysteresis.
4. **Concurrent `ImageAnalysis` failure on `LEGACY` Camera2 devices**: `CameraSessionController` must fall back to `Preview + ImageCapture` cleanly and still apply `PowerManager` thermal degradation callbacks even when `ImageAnalysis` is null.
5. **Untouched original preservation on capture**: `PrivateOriginalStore` / `OffscreenCaptureProcessor` must write/keep the untouched original JPEG before any processing and never overwrite it even if processing or `bypass` runs.

---

### Task 1: Project Scaffold, Git Init, Dependencies & Pigeon Contract

**Files:**
- Create: `pubspec.yaml`, `pigeons/camera_bridge.dart`, `lib/core/bridge/camera_bridge.g.dart`
- Create: `android/app/build.gradle.kts`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/bridge/CameraBridge.g.kt`
- Create: `.planning/ROADMAP.md`, `.planning/STATE.md`
- Test: `test/core/bridge/camera_models_test.dart`

**Interfaces:**
- Produces: Pigeon API `CameraHostApi` (`initialize`, `bindCamera`, `disposeCamera`, `capturePhoto`, `switchLens`, `setZoom`, `setExposureBias`, `setFocusPoint`, `setLookPreferences`, `setRawPreviewBypass`), `CameraTelemetryApi` (`onCameraStateChanged`, `onCapabilitiesUpdated`, `onPipelineMetrics`, `onAiTelemetry`, `onCameraError`), and DTOs `BridgeProcessingSystem`, `BridgeRuntimeQualityMode`, `BridgeHdrMode`, `BridgeMood`, `BridgeThermalTier`, `CameraCapabilitiesDto`, `PipelineMetricsDto`, `LookPreferencesDto`, `CaptureResultDto`.

- [ ] **Step 1: Scaffold Flutter Android project & configure dependencies**
  Run `flutter create --org com.aiphotographer --project-name ai_photographer --platforms android .` in `e:\ai photographer` (preserving `docs/`), update `pubspec.yaml` (`flutter_riverpod`, `go_router`, `permission_handler`, `path_provider`, `shared_preferences`, `pigeon`, `mocktail`), `android/app/build.gradle.kts` (`compileSdk = 35`, `minSdk = 26`, `targetSdk = 35`, `unitTests.isReturnDefaultValues = true`, CameraX `1.4.2`, `androidx.exifinterface:exifinterface:1.3.7`, `androidx.lifecycle:lifecycle-runtime-ktx:2.8.7`, `androidx.concurrent:concurrent-futures-ktx:1.2.0`, `junit:4.13.2`), and `AndroidManifest.xml` (`CAMERA` permission).
- [ ] **Step 2: Author `pigeons/camera_bridge.dart` & generate Pigeon bindings**
  Run `dart run pigeon --input pigeons/camera_bridge.dart` to generate `lib/core/bridge/camera_bridge.g.dart` and `CameraBridge.g.kt`.
- [ ] **Step 3: Write failing Dart model/bridge test (`test/core/bridge/camera_models_test.dart`)**
  Test enum/DTO construction and default `LookPreferencesDto` (`mood = AUTO`, `hdrMode = AUTO`).
- [ ] **Step 4: Run `flutter test test/core/bridge/camera_models_test.dart` and verify pass**
  Expected: `All tests passed!`
- [ ] **Step 5: Initialize `.planning/STATE.md`, `.planning/ROADMAP.md`, and git baseline commit**
  Run `git init && git add -A && git commit -m "chore: scaffold flutter camerax app and pigeon bridge"`.

---

### Task 2: Layer 2 — Capability Probing & Multi-Signal Tier Selector

**Files:**
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/capability/DeviceCapabilityModels.kt`
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/capability/DeviceCapabilityManager.kt`
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/capability/DevicePerformanceTierSelector.kt`
- Test: `android/app/src/test/kotlin/com/aiphotographer/ai_photographer/camera_engine/capability/DeviceCapabilityAndTierSelectorTest.kt`

**Interfaces:**
- Consumes: `BridgeCameraHardwareLevel`, `BridgeThermalTier` from `CameraBridge.g.kt`.
- Produces: `ProcessingSystem` (`STANDARD`, `ADVANCED`), `RuntimeQualityMode` (`FULL`, `BALANCED`, `CONSERVATIVE`, `SAFE`), `FeatureCapabilityFlags`, `DeviceCapabilitySnapshot`, `TierSelectionResult`, `DeviceCapabilityManager` (`readCpuCapabilities`, `readMemoryCapabilities`, `probeOrGetGpuCapabilities`, `probeCurrentEglGpuCapabilities`, `verifyRgba16fRenderable`, `extractCameraHardwareCapabilities`, `recordLiveGpuFrameTimeMs`, `recordLivePerformanceMetrics`, `recordLut32BenchmarkResult`, `deriveFeatureFlags`, `collectSnapshot`), `DevicePerformanceTierSelector.evaluate(snapshot): TierSelectionResult`.

- [ ] **Step 1: Write failing JUnit tests in `DeviceCapabilityAndTierSelectorTest.kt`**
  Assert:
  1. Galaxy M31 baseline snapshot (8 cores, ~5600 MB RAM, GLES 3.2 `maxTex=4096`, `supportsRgba16fFbo=false`, `LIMITED` HAL, no RAW/ZSL) classifies `ProcessingSystem.STANDARD`.
  2. Never classifies by `hardwareLevel` (`LEVEL3 + RAW + ZSL` without `RGBA16F` or with low RAM or slow FPS → `STANDARD`) or renderer string (`BudgetChipsetString` with verified capabilities → `ADVANCED`).
  3. Independent `FeatureCapabilityFlags` on `ADVANCED` (e.g., `supportsRgba16fFbo=true`, `supports32CubeLut=false`, `supportsAdvancedHdr=false`).
  4. `NaN`/`Infinity` metrics are ignored and latency jitter does not flicker `FeatureCapabilityFlags`.
- [ ] **Step 2: Run `.\gradlew.bat :app:testDebugUnitTest` and verify failure**
  Expected: FAIL (unresolved `DeviceCapabilityManager` / `DevicePerformanceTierSelector`).
- [ ] **Step 3: Implement `DeviceCapabilityModels.kt`, `DeviceCapabilityManager.kt`, and `DevicePerformanceTierSelector.kt`**
  Use Android `ActivityManager`, `EGL14`/`GLES30`, `Camera2CameraInfo`, `CameraInfo`, and concise multi-signal scoring (`MIN_ADVANCED_RAM_MB = 5600L`, `MIN_ADVANCED_SCORE = 70`). Keep `probeGpuOnTempEgl()` returning `null` on EGL failure so failed snapshots are never cached.
- [ ] **Step 4: Run `.\gradlew.bat :app:testDebugUnitTest` and verify pass**
  Expected: `DeviceCapabilityAndTierSelectorTest` PASS (4/4).
- [ ] **Step 5: Commit**
  `git commit -m "feat(layer2): add capability probing and multi-signal tier selector"`

---

### Task 3: Layer 2 — Runtime Adaptation & Processing Profile Factory

**Files:**
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/capability/RuntimePerformanceManager.kt`
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/capability/ProcessingProfileFactory.kt`
- Test: `android/app/src/test/kotlin/com/aiphotographer/ai_photographer/camera_engine/capability/RuntimePerformanceAndProfileFactoryTest.kt`

**Interfaces:**
- Consumes: `ProcessingSystem`, `RuntimeQualityMode`, `FeatureCapabilityFlags`, `RuntimeTelemetrySample`, `ProcessingProfile` from Task 2.
- Produces: `RuntimePerformanceManager(initialMode, recoveryWindowsRequired = 3)` (`evaluate(sample)`, `reset(mode)`, `currentMode()`), `ProcessingProfileFactory.create(system, qualityMode, flags)` and `createDefaultStandard()`.

- [ ] **Step 1: Write failing JUnit tests in `RuntimePerformanceAndProfileFactoryTest.kt`**
  Assert:
  1. Cold start (`0.0`) and `NaN`/`Infinity` telemetry do not trigger false degradation.
  2. Immediate downgrade on severe thermal / low RAM / FPS drop / GPU spike, and step-by-step recovery (`SAFE → CONSERVATIVE → BALANCED → FULL`) requiring 3 consecutive healthy windows with hysteresis deadbands.
  3. `ProcessingProfileFactory` enforces `STANDARD` (`17³`, `RGBA8`, capture-only bloom, `BASIC` seg, `STANDARD_BRACKET` HDR) and `ADVANCED` fallbacks (sheds `liveBloomEnabled` in `BALANCED`, falls back to `17³` when `!supports32CubeLut`, disables heavy passes in `SAFE`).
  4. Jitter around `15–19 ms` GPU latency holds `BALANCED` without flickering `liveBloomEnabled`.
- [ ] **Step 2: Run `.\gradlew.bat :app:testDebugUnitTest` and verify failure**
  Expected: FAIL (unresolved `RuntimePerformanceManager` / `ProcessingProfileFactory`).
- [ ] **Step 3: Implement `RuntimePerformanceManager.kt` and `ProcessingProfileFactory.kt`**
- [ ] **Step 4: Run `.\gradlew.bat :app:testDebugUnitTest` and verify pass**
  Expected: `RuntimePerformanceAndProfileFactoryTest` PASS (4/4).
- [ ] **Step 5: Commit**
  `git commit -m "feat(layer2): add runtime performance manager and profile factory"`

---

### Task 4: Layer 1 — Shared AI Intelligence Baseline (`AiBrainCoordinator`, `DecisionEngine`)

**Files:**
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/ai/DecisionEngine.kt`
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/ai/AiBrainCoordinator.kt`
- Test: `android/app/src/test/kotlin/com/aiphotographer/ai_photographer/camera_engine/ai/AiEngineUnitTests.kt`

**Interfaces:**
- Consumes: `ProcessingProfile`, `LookPreferencesDto`, `BridgeMood`, `BridgeHdrMode`.
- Produces: `AiDecision(mood, hdrRecommended, evBiasStops, avgLuma, shouldUseHdr, profileSystem, qualityMode)`, `DecisionEngine.decide(avgLuma, prefs, profile): AiDecision`, `AiBrainCoordinator(context)` (`updateProcessingProfile(profile)`, `processFrame(imageProxy, prefs): AiDecision`).

- [ ] **Step 1: Write failing JUnit tests in `AiEngineUnitTests.kt`**
  Assert:
  1. Identical `DecisionEngine.decide(...)` output semantics regardless of `STANDARD` vs `ADVANCED` for the same scene luma & `LookPreferencesDto` (no separate AI engines; `AI Auto` default).
  2. `HDR` control respects `OFF` (never triggers HDR), `ON` (triggers when `profile.hdrTier != OFF`), and `AUTO` (triggers on high-contrast/low-luma thresholds when `profile.hdrTier != OFF`).
  3. `AiBrainCoordinator` respects `ProcessingProfile.aiCadence` throttling interval.
- [ ] **Step 2: Run `.\gradlew.bat :app:testDebugUnitTest` and verify failure**
  Expected: FAIL.
- [ ] **Step 3: Implement `DecisionEngine.kt` and `AiBrainCoordinator.kt`**
  Compute lightweight `ImageProxy` luma sampling inside `AiBrainCoordinator` (respecting `aiCadence.targetAnalysisFps`), delegate decisions to `DecisionEngine`.
- [ ] **Step 4: Run `.\gradlew.bat :app:testDebugUnitTest` and verify pass**
  Expected: `AiEngineUnitTests` PASS.
- [ ] **Step 5: Commit**
  `git commit -m "feat(layer1): add shared DecisionEngine and AiBrainCoordinator baseline"`

---

### Task 5: Layer 3 — CameraX + GLES3 Pass-Through + Non-Destructive Original Store + Host Controller

**Files:**
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/storage/PrivateOriginalStore.kt`
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/gpu/Gles3ShaderRenderer.kt`
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/gpu/OffscreenCaptureProcessor.kt`
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/camera/FrameCadenceTracker.kt`
- Create: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/camera_engine/camera/CameraSessionController.kt`
- Modify: `android/app/src/main/kotlin/com/aiphotographer/ai_photographer/MainActivity.kt`
- Test: `android/app/src/test/kotlin/com/aiphotographer/ai_photographer/camera_engine/storage/PrivateOriginalStoreTest.kt`

**Interfaces:**
- Consumes: `DeviceCapabilityManager`, `DevicePerformanceTierSelector`, `RuntimePerformanceManager`, `ProcessingProfileFactory`, `AiBrainCoordinator`, `CameraHostApi`, `CameraTelemetryApi`.
- Produces: Untouched original storage (`PrivateOriginalStore.saveOriginal(sourceFile, photoId): File`), GLES3 pass-through surface renderer (`Gles3ShaderRenderer` recording live GPU frame time and `probeCurrentEglGpuCapabilities()`), `OffscreenCaptureProcessor` (copies EXIF + preserves original), `CameraSessionController` implementing `CameraHostApi`.

- [ ] **Step 1: Write failing JUnit test in `PrivateOriginalStoreTest.kt`**
  Assert `saveOriginal` preserves exact bytes in an app-private directory and subsequent `processCapture` output never overwrites or mutates the original file.
- [ ] **Step 2: Run `.\gradlew.bat :app:testDebugUnitTest` and verify failure**
  Expected: FAIL.
- [ ] **Step 3: Implement `PrivateOriginalStore.kt`, `Gles3ShaderRenderer.kt`, `OffscreenCaptureProcessor.kt`, `FrameCadenceTracker.kt`, `CameraSessionController.kt`, and wire `MainActivity.kt`**
  Keep shaders minimal pass-through GLES 3.0 (`#version 300 es` + `samplerExternalOES`), bind CameraX `Preview + ImageCapture + ImageAnalysis` with `IllegalArgumentException` 2-stream fallback, attach `PowerManager` thermal listener (`evaluateThermalDegradation`), log `GPU_PROBE`, `CAPABILITY_AUDIT`, `METRICS`, `RUNTIME_ADAPTATION`, and emit telemetry to Flutter.
- [ ] **Step 4: Run `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug` and verify pass**
  Expected: `BUILD SUCCESSFUL`.
- [ ] **Step 5: Commit**
  `git commit -m "feat(layer3): wire CameraX, GLES3 pass-through, original store, and Phase 1 telemetry"`

---

### Task 6: Flutter UI Shell & Automated Widget/Controller Tests

**Files:**
- Create: `lib/app.dart`, `lib/features/camera/application/camera_controller.dart`, `lib/features/camera/presentation/camera_screen.dart`, `lib/features/onboarding/onboarding_screen.dart`, `lib/features/gallery/gallery_screen.dart`
- Modify: `lib/main.dart`
- Test: `test/features/camera/application/camera_controller_test.dart`, `test/features/camera/presentation/camera_screen_test.dart`

**Interfaces:**
- Consumes: `CameraHostApi`, `CameraTelemetryApi` from `lib/core/bridge/camera_bridge.g.dart`.
- Produces: Riverpod `cameraControllerProvider`, `go_router` routes (`/onboarding`, `/camera`, `/gallery`), camera screen with viewfinder `Texture`, shutter, lens toggle, Mood selector (`Auto/Natural/Studio/Cozy/B&W`), HDR toggle (`Auto/On/Off`), Phase 1 diagnostic pill (`STANDARD/ADVANCED · FULL/BALANCED/CONSERVATIVE/SAFE · FPS`), and gallery showing processed + untouched original path.

- [ ] **Step 1: Write failing Flutter controller & widget tests using `mocktail`**
  Test initialization, permission gate, `capturePhoto` preventing duplicate in-flight captures, mood/HDR state updates, and diagnostic pill rendering `STANDARD`/`ADVANCED` + `RuntimeQualityMode`.
- [ ] **Step 2: Run `flutter test` and verify failure**
  Expected: FAIL.
- [ ] **Step 3: Implement minimal Flutter screens & Riverpod controller (`lib/app.dart`, `camera_controller.dart`, `camera_screen.dart`, `onboarding_screen.dart`, `gallery_screen.dart`, `main.dart`)**
- [ ] **Step 4: Run `flutter analyze` and `flutter test`**
  Expected: `No issues found!` and all Flutter tests pass.
- [ ] **Step 5: Commit**
  `git commit -m "feat(flutter): add minimal camera UI, controls, gallery, and tests"`

---

### Task 7: Full Build & Live Physical-Device Verification on Galaxy M31 (`RZ8NA1D510A`)

**Files:**
- Modify: `.planning/STATE.md`, `.planning/ROADMAP.md`

- [ ] **Step 1: Run full host test suites & build debug APK**
  Run `flutter analyze`, `flutter test`, `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug`.
- [ ] **Step 2: Install onto connected Galaxy M31 (`RZ8NA1D510A`) and launch**
  Run `adb -s RZ8NA1D510A install -r build/app/outputs/flutter-apk/app-debug.apk`, grant `CAMERA`, clear logcat, and launch `com.aiphotographer.ai_photographer/.MainActivity`.
- [ ] **Step 3: Inspect `logcat` & capture verification**
  Verify `GPU_PROBE`, `CAPABILITY_AUDIT` (must classify Galaxy M31 as `STANDARD` with reasons + flags), `BOUND`, and `METRICS` (live FPS, GPU ms, AI latency, thermal tier) with zero crashes/ANRs. Trigger capture via UI tap (`adb shell input tap`), verify both untouched original file and processed JPEG exist on device and original is uncorrupted, and test lens flip + mood/HDR toggles.
- [ ] **Step 4: Record real Galaxy M31 measurements in `.planning/STATE.md` and commit**
  Do NOT start Phase A until user visually/functionally approves Phase 1 results.
