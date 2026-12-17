# Project State

- **Current Phase:** Phase A (Semantic Color Intelligence) Complete & Verified on Galaxy M31 — Awaiting Visual Approval Before Phase B
- **Stack:** Flutter 3.29.3 (Riverpod, go_router, permission_handler, shared_preferences, path_provider, Pigeon) + Android Kotlin (CameraX 1.4.2, GLES 3.0, ExifInterface)
- **Verification Device:** Samsung Galaxy M31 (`SM_M315F`, `RZ8NA1D510A`, Android 12 / SDK 31, `arm64-v8a`)

## Phase A Galaxy M31 Verification (2026-12-17)
- `LUT32_BENCHMARK passed=true` on Mali GLES `3.2`; tier stayed `STANDARD` (`score=60`, `17³` LUT baseline, `RGBA8`, `STANDARD_BRACKET` HDR)
- Live preview: `STANDARD · FULL · 30 FPS` (`28.6–31.2 FPS`, `gpuMs = 2.13–5.93 ms`, `aiMs = 0.28–2.11 ms`, `thermal = NOMINAL`)
- Color & WB parity (`4624×3468`, EXIF orientation `6`):
  - Untouched original: `IMG_1797495956000_orig.jpg` (`4,168,745 B`), mean RGB `[0.5165, 0.3854, 0.3236]`
  - Processed `NATURAL` (`warmth=-0.0889`, `tint=+0.0254`): `IMG_1797495956000.jpg` (`4,349,809 B`), mean RGB `[0.5201, 0.3958, 0.3402]`
- Non-destructive post-capture `B&W` edit (`IMG_1797496259799`):
  - Original untouched (`2,600,527 B`, mean RGB `[0.6327, 0.4212, 0.3111]`)
  - Reprocessed `B&W` (`2,709,792 B`, mean RGB `[0.4739, 0.4739, 0.4739]`, std `[0.1744, 0.1744, 0.1744]`)
