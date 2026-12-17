# Ai-Photographer — Phase A (Semantic Color Intelligence) Design Specification

**Date:** 2026-12-17  
**Workspace:** `e:\ai photographer`  
**Prerequisite Met:** Phase 1 Two-System Infrastructure verified via automated tests (`12` Android + `7` Flutter) and live on Samsung Galaxy M31 (`SM_M315F`, `STANDARD` tier).

---

## 1. Intent & Why

Bring **Intelligent Color Science** and **Non-Destructive AI Editing** online on top of the verified Phase 1 two-system foundation while keeping live preview and saved JPEGs visually consistent and never touching the original photograph.

---

## 2. Goals, Non-Goals & Constraints

### Phase A Goals
1. **Shared Semantic Tone × Color (`DecisionEngine` + `AiBrainCoordinator`):**
   - Extend lightweight `ImageProxy` sampling to extract luma percentiles (`p05`, `p50`, `p95`) and RGB channel balance alongside avg luma and dynamic range.
   - Compute `ProcessingUniforms` (`lutIndex`, `lutStrength`, `exposureGain`, `contrast`, `saturation`, `warmth`, `tint`, `skinProtect`, `highlightRolloff`, `shadowLift`, `bypass`) identically for `STANDARD` and `ADVANCED`.
   - **Adaptive White Balance:** Correct cool/warm/green casts gently from scene statistics without forcing warmth onto neutral or daylight photos.
   - **Moods (`Auto / Natural / Studio / Cozy / B&W`):** `AI Auto` selects `Natural`, `Studio`, or `Cozy` by scene lighting/contrast; explicit moods apply their calibrated LUT & tone profile.
2. **3D LUTs (`17³` & `32³`) + GPU Micro-Benchmark:**
   - Bundle `assets/luts/lut_{natural,studio,cozy,bw}_{17,32}.png`.
   - Run a one-time GLES3 `32³` LUT sampling micro-benchmark in `Gles3ShaderRenderer` via `DeviceCapabilityManager.recordLut32BenchmarkResult(...)`; `STANDARD` always uses `17³`, and `ADVANCED` uses `32³` only when benchmarked and not throttled.
3. **Unified GLES 3.0 Shader (`ai_look.vert` + `ai_look.frag`) for Live Preview & Saved JPEG:**
   - Share `AiLookProgram` between `Gles3ShaderRenderer` (OES camera preview) and `OffscreenCaptureProcessor` (tiled `GL_TEXTURE_2D` JPEG export with EXIF preserved).
   - Implement filmic highlight-safe roll-off, luma-preserving contrast, adaptive white balance, YCbCr skin-tone protection (`skinProtect` protecting natural skin hues and limiting oversaturation/red-shift), trilinear 3D LUT sampling, and `uBypass` toggle.
   - Respect `ProcessingProfile`: `17³` vs `32³` LUT, `RGBA8` vs verified `RGBA16F` intermediate pass, `enableDithering`, and `SAFE`-mode graceful reduction.
4. **Non-Destructive Post-Capture Tone × Color Editing & Live Before/After:**
   - Persist per-photo AI decision/uniforms JSON metadata in `PrivateOriginalStore` alongside `originals/<id>_orig.jpg`.
   - Add a live preview **Before/After bypass toggle** on `CameraScreen` and **post-capture Mood + Tone/Color/Warmth editing** in `GalleryScreen` that re-renders from the untouched original via `CameraHostApi.reprocessPhoto(...)`.

### Explicit Non-Goals (Deferred to Phases B–D / HDR)
- No portrait segmentation mask / bokeh blur (Phase B).
- No live or capture highlight Bloom pass (Phase C).
- No multi-frame HDR exposure fusion (Phase D / HDR).

---

## 3. Verification & Visual Checkpoint

- Automated tests: Kotlin JUnit tests (`DecisionEngine` adaptive WB/moods/skin-protect & `STANDARD`/`ADVANCED` parity, `ProcessingUniforms` clamping, `PrivateOriginalStore` metadata sidecar, `OffscreenCaptureProcessor` parity logic) + Flutter controller/widget tests + `flutter analyze`.
- Physical-device verification on **Samsung Galaxy M31**: test live preview + Before/After bypass + saved JPEG vs untouched original + post-capture mood re-edit, then **stop for your visual verification** before Phase B.
