# Phase A — Semantic Color Intelligence Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Implement Semantic Tone × Color, adaptive white balance, YCbCr skin-tone protection, `17³`/`32³` 3D LUTs with GPU benchmarking, unified live-preview/saved-JPEG GLES 3.0 rendering, live Before/After bypass, and non-destructive post-capture editing.

**Architecture:** One shared Layer 1 `DecisionEngine` + `AiBrainCoordinator` derives `ProcessingUniforms` from `ImageProxy` luma percentiles and RGB channel means for both `STANDARD` and `ADVANCED`. Layer 3 shares `assets/shaders/ai_look.vert` + `assets/shaders/ai_look.frag` via `AiLookProgram` across `Gles3ShaderRenderer` (preview) and `OffscreenCaptureProcessor` (JPEG export + post-capture re-edit from `originals/<id>_orig.jpg`).

**Tech Stack:** Flutter `3.29.3`, `flutter_riverpod`, `pigeon`, `mocktail`, Android Kotlin, CameraX `1.4.2`, GLES `3.0`, `org.json.JSONObject`, `androidx.exifinterface`, `JUnit 4`.

**Spec:** [2026-12-17-phase-a-semantic-color-design.md](file:///e:/ai%20photographer/docs/superpowers/specs/2026-12-17-phase-a-semantic-color-design.md)

## Tasks
- [ ] **Task A1**: Generate `17³` & `32³` LUT PNGs (`assets/luts/`), write `assets/shaders/ai_look.{vert,frag}`, register assets, and add `reprocessPhoto` + `CaptureEditDto` to Pigeon.
- [ ] **Task A2**: TDD `ProcessingUniforms` (+ `UniformSmoother` & JSON serialization) and upgrade `DecisionEngine` + `AiBrainCoordinator` with adaptive WB, semantic Tone × Color, skin-tone protection, and `Auto/Natural/Studio/Cozy/B&W` moods.
- [ ] **Task A3**: TDD `PrivateOriginalStore` metadata sidecars; implement shared `AiLookProgram` + `32³` LUT micro-benchmark + GLES3 shader wiring in `Gles3ShaderRenderer` and tiled `OffscreenCaptureProcessor` (`reprocessFromOriginal`, EXIF + untouched original preservation).
- [ ] **Task A4**: Wire `CameraSessionController` (`reprocessPhoto`, live uniforms, `32³` benchmark re-evaluation) + Flutter `CameraScreen` Before/After bypass & `GalleryScreen` post-capture editor + unit/widget tests.
- [ ] **Task A5**: Run `flutter analyze`, `flutter test`, `:app:testDebugUnitTest --rerun-tasks`, `flutter build apk --debug`, and verify on Galaxy M31 if connected; stop for visual verification before Phase B.
