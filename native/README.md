# Native bridge stub (macOS arm64)

This folder contains a JNI stub for the Metal backend bridge.

## Build (manual)

1. Ensure `JAVA_HOME` points to your JDK.
2. Build dynamic library from repo root:

```bash
./native/build_macos_arm64.sh
```

3. Run Java with either:
- `-Drunelite.metal.native.path=/absolute/path/to/librunelite_metal.dylib`
- or place the library on `java.library.path` as `runelite_metal`.

## Current behavior

- JNI bridge creates a native Metal context handle.
- Initialize path attempts JAWT SurfaceLayers layer attachment.
- Resize updates layer geometry and drawable size.
- `clearPresent` performs a clear pass + present with inflight semaphore control.
- The render encoder now explicitly sets viewport to the drawable texture size each frame (with safe 1x1 fallback when drawable size is zero).
- Command-buffer completion handlers now log throttled diagnostics for non-completed/error command-buffer states including status and localized error text.
- M2 upload path is now partially in place: Java now passes UI pixels each frame, native creates/recreates
  a BGRA8 UI texture when dimensions change, uploads with `replaceRegion`, and renders a fullscreen
  textured pass with overlay tinting. If UI pipeline or texture upload fails, rendering falls back to clear-only.
- The UI upload path validates incoming array size using `GetArrayLength`, performs overflow-safe pixel-count checks
  before `replaceRegion`, uses `GetPrimitiveArrayCritical` + `ReleasePrimitiveArrayCritical` with `JNI_ABORT`,
  and logs native warnings with a 5-second per-key throttle for noisy paths.
- `clearPresent` records per-context counters for UI path outcomes (`clearOnly`, `staged*`, `replace*`, payload validation, and draw timing),
  and emits a throttled health summary every 300 frames.
- Summary format is:
  - `frame`: total `clearPresent` calls for this context.
  - `drawableNil`: how many times the CAMetalLayer drawable was `nil`.
  - `invalidPayload`: frames where the UI payload could not pass size validation.
  - `stagedAttempts`: times staged upload was attempted.
  - `stagedUpload`: successful vs failed staged uploads.
  - `stagedDraw`: successful vs failed UI draws from staged textures.
  - `replaceDraw`: successful vs failed replaceRegion draws.
  - `sceneTriangle`: attempts/successes/failures for optional native scene-test triangle rendering.
  - `clearOnly`: clear-only fallback frames.
  - `cooldown`: remaining staged cooldown frames.
  - `consecutiveFailures`: staged consecutive failure counter.

## UI upload path

- Runtime toggle `useStagedUiUpload` (default `true`) enables an optional staging upload path.
- When enabled, native uses three shared staging buffers and a blit into a private sampled UI texture.
- Set `useStagedUiUpload` to `false` to force the legacy `replaceRegion` upload path.
- The plugin still supports clear-only rendering when UI upload is invalid or disabled.
- Staged uploads now use adaptive fallback:
  - Consecutive staged failures (upload or staged draw fail) are counted per context.
  - After 10 consecutive staged failures, staged attempts pause for 300 valid-payload frames (cooldown).
  - While cooldown is active, staged upload/draw is skipped and replaceRegion is used directly.
  - ReplaceRegion remains the fallback path when staged upload/draw fails; clear-only remains the last fallback.

## Scene test triangle

- Added an M3 native scene pass controlled by `sceneTestTriangleEnabled`.
- When enabled, `clearPresent` compiles a small in-file MSL pipeline once and draws a hardcoded RGB triangle in NDC before UI blit.
- The triangle pipeline is lazy-initialized; compile/create failures are logged once, draw failures are throttled.
- Failures in test-triangle setup or rendering never block clear/present or UI blit flow.
