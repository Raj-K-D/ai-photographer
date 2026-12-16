# Ai-Photographer — Phase 0 & Phase 1 Design Specification

**Date:** 2026-12-16  
**Workspace:** `e:\ai photographer`  
**Target Device (Baseline Verification):** Samsung Galaxy M31 (`SM_M315F`, Android 12 / SDK 31, `arm64-v8a`)

---

## 1. Intent & Why

Build an AI-powered computational photography camera app from a clean slate in `e:\ai photographer` that automatically captures the best possible photograph for the scene without requiring photography expertise or manual editing.

The app runs **one shared AI intelligence layer** across **two automatically selected processing systems**:
- **`STANDARD`** — optimized for broad Android compatibility and stability (`17³` LUT baseline, `RGBA8`, lightweight AI cadence, capture-only Bloom gate, basic segmentation gate).
- **`ADVANCED`** — enhanced computational photography on hardware-verified capable devices (`32³` LUT subject to benchmarking, `RGBA16F` when FBO completeness is verified, higher AI cadence, adaptive live Bloom gate, enhanced segmentation/portrait refinement, advanced HDR where supported).

To prevent regressions and guesswork, implementation proceeds strictly phase-by-phase with automated tests and physical-device verification on the Galaxy M31 before starting **Phase A (Semantic Color Intelligence)**.

---

## 2. Approaches Considered

1. **Flutter UI + Android Kotlin Native Engine (Chosen)**
   - **Architecture:** Flutter (`Riverpod`, `go_router`, `Pigeon`) handles the camera UI, mood/HDR controls, non-destructive gallery/editor shell, and settings. Android Kotlin (`CameraX 1.4.2`, `GLES 3.0`, `MediaPipe/LiteRT` in later phases) handles camera lifecycle, frame analysis, AI coordination, GPU rendering, offscreen JPEG processing, and hardware probing.
   - **Trade-off:** Requires maintaining a typed Pigeon + `SurfaceTexture` bridge between Dart and Kotlin, in exchange for keeping the exact stack used previously and cleanly isolating UI from the native camera/GPU engine.
2. **Pure Native Android (Kotlin + Jetpack Compose) (Not Chosen)**
   - **Trade-off:** Avoids the Flutter/Pigeon texture bridge, but drops Flutter UI portability; the user explicitly selected the Flutter + Kotlin stack.

---

## 3. Goals, Non-Goals & Anti-Goals

### Phase 0 & Phase 1 Goals
1. **Clean Project Bootstrap (Phase 0):** Initialize a minimal, warning-free Flutter + Android Kotlin (`CameraX 1.4.2` + `GLES 3.0` + `Pigeon`) workspace in `e:\ai photographer`, establish baseline architecture docs and `.planning/` tracking, and verify `flutter test`, `flutter analyze`, and Android unit tests + APK build on the connected Galaxy M31.
2. **Layer 1 — Shared AI Intelligence Baseline:** Implement `AiBrainCoordinator` and `DecisionEngine` as a single shared decision path consumed by both `STANDARD` and `ADVANCED` profiles, respecting `AiCadenceProfile` intervals and enable flags, plus product controls (`AI Auto` default, `Auto / Natural / Studio / Cozy / B&W` mood, `Auto / On / Off` HDR).
3. **Layer 2 — Device Capability Management (Phase 1):**
   - `DeviceCapabilityManager`: probes CPU cores/64-bit/frequency, `ActivityManager` + JVM heap memory, EGL/GLES3 (`GL_MAX_TEXTURE_SIZE`, `GL_MAX_RENDERBUFFER_SIZE`, `verifyRgba16fRenderable()`, float/half-float extensions), Camera2/CameraX (`INFO_SUPPORTED_HARDWARE_LEVEL`, RAW, OIS, ZSL, EV range, concurrent analysis, HDR extension), and live EMA FPS/GPU/AI metrics; rejects non-finite (`NaN`/`Infinity`) inputs and never caches failed EGL fallback snapshots.
   - `DevicePerformanceTierSelector`: multi-signal `STANDARD` vs `ADVANCED` selection + 0–100 score; never classifies from chipset/renderer names, marketing specs, or Camera2 `hardwareLevel` alone.
   - `RuntimePerformanceManager`: `FULL`, `BALANCED`, `CONSERVATIVE`, `SAFE` adaptation driven by measured FPS, GPU frame latency, AI latency, memory pressure, and thermal status — fast downgrade to protect stability, 3-window hysteresis step-up recovery.
   - `ProcessingProfileFactory`: produces concrete `ProcessingProfile` instances gated independently by `FeatureCapabilityFlags` and `RuntimeQualityMode` with graceful fallbacks.
4. **Layer 3 — CameraX + GLES3 Foundation + Original Preservation:**
   - CameraX `Preview` → `SurfaceTexture` → `Gles3ShaderRenderer` (pass-through shader measuring real GPU frame time, no Phase A color/LUT grading yet) → Flutter `Texture`.
   - CameraX `ImageCapture` + `OffscreenCaptureProcessor` saving an **untouched original** alongside the processed JPEG (`PrivateOriginalStore` / app-private original store + MediaStore/gallery output).
   - CameraX `ImageAnalysis` with `LEGACY` fallback (degrades cleanly to `Preview + ImageCapture` if 3-stream concurrent binding throws `IllegalArgumentException`).
   - Structured `logcat` telemetry (`GPU_PROBE`, `CAPABILITY_AUDIT`, `METRICS`, `RUNTIME_ADAPTATION`) and a lightweight on-screen diagnostic chip/banner for Phase 1 verification.

### Explicit Non-Goals for Phase 1
- **Do NOT** implement Phase A Tone × Color, 17³/32³ LUT grading, or skin-tone protection yet.
- **Do NOT** implement Phase B/C/D segmentation bokeh, highlight bloom rendering, or multi-frame HDR fusion yet (`ProcessingProfile` flags and `OFF`/`STANDARD_BRACKET`/`ADVANCED_HDR` gates are wired and logged, while heavy shaders wait for their approved phases).

### Mandatory Rules (Anti-Goals)
1. Preserve clean CameraX architecture — no full Camera2 raw-YUV rewrite.
2. No hardcoded phone-model compatibility lists as primary detection.
3. No assumption that every `ADVANCED` device supports every advanced feature.
4. No separate AI decision engines for `STANDARD` and `ADVANCED`.
5. No overwriting original photographs.
6. No unsupported GPU format assumptions (`RGBA16F` used only when FBO completeness is verified).
7. No feature compromises camera stability.
8. Automated tests + physical-device verification on Galaxy M31 required before Phase A.

---

## 4. Builder Calls (Explicit Defaults)

- **App / Build Config:** `applicationId = "com.aiphotographer.ai_photographer"`, `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`, Java/Kotlin `17`, CameraX `1.4.2`.
- **Flutter Packages:** `flutter_riverpod`, `go_router`, `shared_preferences`, `permission_handler`, `path_provider`, `pigeon` (dev), `mocktail` (dev).
- **Phase 1 Camera UI:** Onboarding permission gate, camera viewfinder with shutter, lens switch, Mood selector (`Auto`, `Natural`, `Studio`, `Cozy`, `B&W`), HDR toggle (`Auto`, `On`, `Off`), Before/After/Original viewer for captured photos, and a Phase 1 capability/mode telemetry pill (`STANDARD`/`ADVANCED` + `FULL/BALANCED/CONSERVATIVE/SAFE`).
- **ML Model Assets:** Deferred until AI/Color phases so Phase 1 stays zero-bloat and verifies the camera, GLES3, and two-system foundation cleanly first.
