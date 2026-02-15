# Metal Backend Plan (Apple Silicon Only)

## Scope

Goal: Build a RuneLite renderer backend that uses Apple Metal on macOS arm64 (M1/M2/M3/M4).

Out of scope for now:
- Intel Mac support
- Windows/Linux support
- Plugin Hub distribution constraints

## High-level architecture

1. Java plugin layer
- Registers via `client.setDrawCallbacks(...)`.
- Owns lifecycle: startup, shutdown, resize, scene load/swap.
- Converts RuneLite draw events into backend-neutral render commands.

2. Backend interface layer (Java)
- Defines a small renderer contract (`initialize`, `drawFrame`, `resize`, `destroy`).
- Allows swapping backend implementation without changing plugin logic.

3. Metal bridge layer (JNI)
- Java calls native bridge methods.
- Native code creates Metal device, command queue, drawable/surface integration.
- Native code handles pipeline state, buffers, textures, and render pass submission.

4. Shader/tooling layer
- Keep a shader source-of-truth that can target Metal.
- Initial milestone can use hand-written `.metal` shaders.
- Later milestone can evaluate automated translation from GLSL subset to MSL.

## Critical unknowns to resolve early

1. AWT/Canvas presentation path
- Confirm how we present Metal output into RuneLite's canvas reliably on macOS arm64.

2. Native packaging
- Decide packaging strategy for `.dylib` and loading path in development and release.

3. Frame pacing and sync
- Verify stable present timing without stutter or runaway CPU.

## Milestones

## M0: Environment and boundaries

Deliverables:
- Runnable spike plugin shell with DrawCallbacks hooks.
- Backend interface and no-op backend implementation.
- JNI bridge skeleton with explicit "not implemented" native calls.

Exit criteria:
- Plugin starts/stops cleanly.
- No crashes on toggling plugin or resizing canvas.

## M1: Metal clear+present proof of life

Deliverables:
- Native Metal device/queue/surface init on Apple Silicon.
- Frame render pass that clears to a color and presents every frame.
- Resize handling and robust teardown/reinit.

Exit criteria:
- Stable clear color output in RuneLite canvas for 30+ minutes.
- No leaks on repeated enable/disable cycles.

## M2: UI blit parity

Deliverables:
- Upload Java UI buffer as texture each frame.
- Composite UI texture correctly with alpha.

Exit criteria:
- UI is readable, scaled correctly, and free of major artifacts.

## M3: Scene geometry path

Deliverables:
- Upload scene/model vertex data into Metal buffers.
- Opaque pass rendering with depth test.

Exit criteria:
- Core world renders with correct camera transform and culling.

## M4: Alpha/fog/texture features

Deliverables:
- Alpha pass ordering strategy.
- Texture array support and fog/color logic parity.

Exit criteria:
- Visual parity with baseline GPU plugin for common gameplay scenarios.

## M5: Performance and stability

Deliverables:
- CPU/GPU frame-time instrumentation.
- Buffer recycling and upload path optimization.
- Stress test profiles.

Exit criteria:
- Meets performance target on M-series test machines.

## Immediate next tasks

1. Create plugin shell + backend interface.
2. Implement JNI load + native stub contract.
3. Build minimal `.dylib` that logs initialize/draw/resize/destroy calls.
4. Replace logs with real Metal clear+present path.

