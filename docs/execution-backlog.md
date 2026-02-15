# Execution Backlog (From Research)

## Locked decisions

1. Runtime target: macOS arm64 (Apple Silicon only).
2. Integration path: JAWT SurfaceLayers with `CAMetalLayer` for M1.
3. Bridge layer: JNI with a thin native C/ObjC++ ABI.
4. Draw entrypoint: `DrawCallbacks.draw(int overlayColor)`.

## Delivery constraint

Plugin Hub distribution is blocked for JNI plugins, so this project should be treated as a fork/sideload distribution path.

## M1 tasks (clear + present)

1. ✅ Replace `native/src/metal_bridge_stub.mm` with an ObjC++ implementation that:
- Gets JAWT drawing surface info from Java `Canvas`.
- Installs `CAMetalLayer` via the SurfaceLayers path.
- Creates `MTLDevice`, `MTLCommandQueue`, and inflight semaphore.

2. ✅ Implement `MetalBridge.clearPresent(...)` in native:
- Acquire drawable late.
- Clear render pass + present + commit.
- Avoid blocking waits in frame path.

3. ✅ Implement resize in native:
- Update layer frame and drawable size from pixel dimensions and scale.

4. ✅ Add instrumentation logs:
- Init success/failure.
- Drawable timeout/nil frequency.
- Resize events and pixel dimensions.

## M2 tasks (UI blit)

1. In-progress: Add native API for UI upload and blit:
- ✅ Accept int[] UI buffer payload from Java.
- ✅ Upload to Metal texture (replaceRegion, recreate on size change).
- ✅ Draw fullscreen textured pass with overlay tinting.
- ✅ Fall back to clear-only when UI pipeline/path upload fails.
- ✅ Harden clear-present UI path:
  - Add UI payload size validation in native layer (`GetArrayLength` + overflow-safe pixel-count checks).
  - Switch UI upload to `GetPrimitiveArrayCritical` with `JNI_ABORT` release.
  - Add per-warning-key native throttling for noisy warnings (5-second window).
  - Add configurable clear-only fallback toggle (`uiBlitEnabled`) for plugin-side debug mode.

2. Add upload resource strategy:
- ✅ Start with correctness (`replaceRegion`).
- ✅ Deferred to ring-buffer staging path after correctness pass.

3. Validate stretched/non-stretched modes and Retina scaling behavior.

4. ✅ Add adaptive staged UI fallback:
- ✅ Track per-frame path counters for staged/replace/clear behavior.
- ✅ Add staged failure cooldown:
  - Count consecutive staged failures (upload or draw failures only when staged path is attempted).
  - Enter 300-frame staged cooldown after 10 consecutive failures.
  - Decrement cooldown by one per valid UI payload frame and skip staged attempts during cooldown.
- ✅ Add periodic throttled health summary output every 300 frames including cooldown state.

## Deferred until M1/M2 pass

1. Scene geometry pipelines.
2. Shader translation pipeline (GLSL -> SPIR-V -> MSL).
3. Full parity tuning and performance hardening.

## M3 tasks (scene test triangle)

1. ✅ Add plugin config toggle for test triangle:
- Key `sceneTestTriangleEnabled`.
- `name = "Scene test triangle"`
- `description = "Render a native Metal test triangle before UI blit"`
- default `false`.

2. ✅ Thread toggle through native frame path:
- Wired from plugin draw callback to backend and native clear/present call.

3. ✅ Added native scene test triangle pipeline:
- Added minimal hardcoded MSL vertex + fragment shaders for RGB triangle in NDC.
- Added lazy scene triangle pipeline init with one-time compile/create logging.
- Added clearPresent render path that draws triangle immediately after encoder creation and before UI blit.
- Added explicit render encoder viewport initialization for full drawable dimensions to avoid viewport drift.

4. ✅ Safety and fallback behavior kept:
- Triangle errors log throttled warnings and continue into existing clear/UI flow.
- Existing clear + UI behavior preserved; failures do not abort frame presentation.
- Triangle draw diagnostics now distinguish pipeline-init failures vs draw-stage failures; draw attempts/success/fail are counted per context.
- Command-buffer completion diagnostics added with throttled warnings for non-completed statuses and localized errors.

## M2 staged UI upload status

- ✅ Added optional staged UI upload path (`useStagedUiUpload`) with default `true`.
- ✅ Staged path uses three shared staging buffers and per-frame ring rotation.
- ✅ Staged path uploads through buffer->texture blit into a private sampled UI texture, then renders in the UI pass.
- ✅ Existing `replaceRegion` upload path remains available as runtime fallback and is used when staged path is disabled or fails.
- ✅ Adaptive staged fallback is enabled: repeated staged failures trigger a 300-frame cooldown; clear-present stays on replaceRegion during cooldown and logs counters periodically.
