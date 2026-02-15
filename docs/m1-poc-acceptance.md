# M1 PoC Acceptance (Apple Silicon Plugin Path)

## Decision lock

- Delivery model: plugin-only
- CPU targets: Apple Silicon only (`arm64`)
- Test devices:
  - MacBook Pro (M1 Pro)
  - MacBook Air (M4)

## M1 objective

Render a stable Metal clear color into the RuneLite canvas using JAWT SurfaceLayers + `CAMetalLayer`, controlled by plugin lifecycle hooks.

## Hard acceptance criteria

1. Lifecycle stability
- Plugin can be enabled and disabled 50 times without crash.
- No native crash when resizing or moving the window between displays.

2. Frame delivery
- Clear color is visible and updates every frame.
- No long frame stalls (>500ms) during 30 minutes of idle rendering.
- `nextDrawable` timeout/nil path is handled without crash.

3. Resize correctness
- After any window resize, output fully covers target area and is not stretched incorrectly.

4. Resource cleanup
- Native resources are released on plugin stop.
- Re-enable allocates new resources cleanly (no stale handles reused).

5. Architecture guardrails
- Plugin fails fast on non-macOS or non-arm64 with clear error message.
- OpenGL path is not touched by this scaffold.

## Diagnostics required for M1

- Startup log: OS, arch, backend selected, native library load result.
- Per-resize log: new width/height and success/failure.
- Shutdown log: resource teardown completed.

## Exit artifact checklist

- One demo recording per device (M1 Pro and M4 Air).
- One stress test run log (enable/disable and resize loop).
- One known-issues list for M2.
