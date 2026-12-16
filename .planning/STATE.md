# Project State

- **Current Phase:** Phase 1 Complete & Verified on Galaxy M31 — Awaiting Visual/User Approval for Phase A
- **Stack:** Flutter 3.29.3 (Riverpod, go_router, permission_handler, shared_preferences, path_provider, Pigeon) + Android Kotlin (CameraX 1.4.2, GLES 3.0, ExifInterface)
- **Connected Verification Device:** Samsung Galaxy M31 (`SM_M315F`, `RZ8NA1D510A`, Android 12 / SDK 31, `arm64-v8a`)

## Galaxy M31 Measured Baseline (2026-12-16)
- **CPU:** 8 cores, 64-bit (`arm64-v8a`)
- **Memory:** `5572 MB` total RAM (`1552–2211 MB` available during camera session)
- **GPU / GLES:** OpenGL ES `3.2`, `GL_MAX_TEXTURE_SIZE = 16383`, `RGBA16F` FBO verified (`true`), GPU pass-through frame time `2.38–5.01 ms`
- **Camera2 / CameraX:** `BACK` & `FRONT` both `LIMITED`, `RAW = false`, `ZSL = false`, concurrent `ImageAnalysis` `true`
- **Tier Classification:** `STANDARD` (`score = 60` rear / `52` front, reasons: `total=5572MB < 5600MB`, `raw=false,zsl=false`, `score<70`)
- **Runtime Adaptation:** Rear indoor low-light (`14.9–21.0 FPS`, `aiMs = 0.71–1.57 ms`) adapted `FULL -> CONSERVATIVE`; Front (`25.0 FPS`, `aiMs = 0.35 ms`) ran `FULL`
- **Capture & Original Store:** Verified `IMG_1797440617098_orig.jpg` (`5,915,048 B`) preserved untouched alongside `IMG_1797440617098.jpg` (`5,915,142 B`)
