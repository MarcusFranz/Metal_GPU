# M1 Manual Test Plan (M1 Pro + M4 Air)

Use this for PoC validation on Apple Silicon machines.

## Scope

- Devices: MacBook Pro (M1 Pro), MacBook Air (M4)
- Goal: verify `MetalGpuPlugin` starts, renders, handles resize, and shuts down without native crash.

## Prerequisites

- Apple Silicon macOS with Java 11.
- You can build and run RuneLite from source in this repo.
- A writable terminal and a fresh clone of `/Users/marcus/code/runelite-metal` (repo root).

## 1) Build dylib

From repo root:

1. `./native/build_macos_arm64.sh`
2. Confirm output:
   - `native/src/librunelite_metal.dylib`
3. Confirm arch:
   - `file native/src/librunelite_metal.dylib`
   - Expected output includes `arm64`.

## 2) Run plugin (same command for both devices)

From repo root:

```bash
METAL_DYLIB="$(pwd)/native/src/librunelite_metal.dylib" ./gradlew runMetal
```

Expected bootstrap behavior:

1. RuneLite starts.
2. In RuneLite plugin list, enable **Metal GPU**.
3. Confirm plugin config can optionally show **Native Library Path** (`/absolute/path/to/native/src/librunelite_metal.dylib`).
4. Observe run-time behavior in the client canvas.

## 3) Expected logs

- On successful startup:
  - `INFO com.marcusfranz.metalgpu.backend.MetalPluginController - Metal backend selected: MetalRenderBackend`
  - `INFO com.marcusfranz.metalgpu.MetalGpuPlugin - Metal GPU startup metrics: <WIDTH>x<HEIGHT> scale <SX>x<SY> in <MS>ms`
  - `INFO com.marcusfranz.metalgpu.backend.metal.MetalRenderBackend - MetalRenderBackend initialized: handle=0x<HEX> <W>x<H> (<SX>x<SY>) in <MS>ms`
- Optional, if debug logging is enabled:
  - `DEBUG com.marcusfranz.metalgpu.backend.metal.MetalRenderBackend - MetalRenderBackend resized to <W>x<H> (<SX>x<SY>) in <MS>ms`
- On disable:
  - `INFO com.marcusfranz.metalgpu.MetalGpuPlugin - Metal GPU backend stopped`
- Expected normal failure messages:
  - `WARN com.marcusfranz.metalgpu.MetalGpuPlugin - Metal GPU plugin requires macOS arm64 (Apple Silicon)`
  - `ERROR com.marcusfranz.metalgpu.MetalGpuPlugin - Failed to start Metal GPU backend`
  - `ERROR com.marcusfranz.metalgpu.MetalGpuPlugin - Metal GPU frame failed`
  - `WARN`/`ERROR` UI-path messages should not become continuous under stable UI rendering.

## 3.5) M2 UI checks

1. In-game UI visibility:
   - Open inventory or chat interfaces and confirm they remain visible on top of rendered output.
   - Confirm the UI looks plausible when rapidly moving/resizing the RuneLite window.
2. UI blit toggle:
   - In plugin config, confirm **Enable UI blit**:
     - `true`: UI upload is active and clear+blit frames should render visible UI.
     - `false`: UI upload is forced off and rendering remains stable in clear-only mode.
3. Resize integrity:
   - Resize between multiple resolutions while keeping an active UI open.
   - Verify UI does not disappear or appear permanently stretched after resize cycles.

## 4) Manual execution on M1 Pro

1. Follow section 1 on the M1 Pro host.
2. Run section 2.
3. Confirm:
   - Plugin enables from disabled state.
   - Canvas renders clear color updates (any non-frozen frame updates are acceptable for this PoC).
   - No immediate JVM crash.
4. Resize RuneLite window in multiple directions.
5. Disable and re-enable plugin once in the same session.
6. Shut down RuneLite and confirm exit logs from `MetalGpuPlugin`.

## 5) Manual execution on M4 Air

1. Repeat all steps from section 1 and 2 on the M4 Air host.
2. Repeat all visual/runtime checks from section 4.
3. Perform a short movement: drag game window between displays if available, then resize.

## Pass/fail checklist

- [ ] Native dylib built successfully on both devices.
- [ ] `librunelite_metal.dylib` is `arm64`.
- [ ] `runMetal` launches RuneLite from command line without pre-startup config errors.
- [ ] Metal GPU plugin can be enabled in the plugin list.
- [ ] Startup logs include both expected INFO lines within 30 seconds.
- [ ] No startup crashes on initial enable.
- [ ] Repeated frame rendering proceeds without continuous frame exceptions.
- [ ] Window resize triggers expected behavior (no blank/frozen frame during resize).
- [ ] Disabling plugin logs stop line and does not crash on shutdown.
- [ ] Re-enable works without JVM/native hard failure.
- [ ] Device-specific notes are recorded for both M1 Pro and M4 Air.

## Known-issues template

For each bug/oddity, fill one entry per row and keep timestamp + logs attached.

| Date/Device | Severity | Symptom | Repro steps | Expected | Actual | Evidence (log tail/snippet) | Workaround | Status |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| YYYY-MM-DD / <M1 Pro or M4 Air> | P0/P1/P2 |  |  |  |  |  |  | Open / Investigate / Won't Fix |

Example:

- `2026-02-14 / M1 Pro / P1 / Plugin crashes on re-enable after disable (2nd cycle).`
