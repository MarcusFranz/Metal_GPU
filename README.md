# metal-gpu

RuneLite external plugin project targeting an Apple Silicon-first Metal backend experiment.

## Current status

- Java 11 RuneLite plugin skeleton is initialized.
- Plugin entrypoint: `com.marcusfranz.metalgpu.MetalGpuPlugin`
- Backend boundary is in place (`RenderBackend` + `MetalRenderBackend` JNI bridge).
- Native bridge stub exists in `native/src/metal_bridge_stub.mm`.
- Canvas-aware JNI contract is in place for the M1 JAWT SurfaceLayers bring-up.

## Distribution note

- JNI is required for the Metal backend.
- Plugin Hub distribution is therefore not a target path for this project.

## Important paths

- Plugin code: `src/main/java/com/marcusfranz/metalgpu/`
- Plugin metadata: `runelite-plugin.properties`
- Native stub + build notes: `native/`
- Planning docs: `docs/`
- Manual M1 test plan: `docs/m1-manual-test.md`

## Dev notes

- Target JDK: `11`
- Run dev client via Gradle task: `./gradlew run`
- Execution backlog: `docs/execution-backlog.md`

## Automated loops

- Fast non-visual smoke/perf loop:
  - `./scripts/metal_autoloop.sh --watch`
  - Default is real scene mode (`scenePayload=1` required; fails if not logged in).
  - Optional fallback to pure presentation smoke:
    - `METAL_AUTOLOOP_FORCE_SOLID_TEST=1 ./scripts/metal_autoloop.sh --once`
- Visual E2E loop (launches RuneLite, pans camera with arrow keys, captures screenshots):
  - `./scripts/metal_visual_autoloop.sh --watch`
  - Auto-clicks the login `Play now` region by default (`METAL_VISUAL_CLICK_PLAY_NOW=1`).
  - Optional login helper (press Enter repeatedly during startup):
    - `METAL_VISUAL_PRESS_ENTER_LOGIN=1 ./scripts/metal_visual_autoloop.sh --once`
  - Optional credential macro:
    - `METAL_VISUAL_LOGIN_USERNAME='your_user' METAL_VISUAL_LOGIN_PASSWORD='your_pass' ./scripts/metal_visual_autoloop.sh --once`
  - Requires macOS Accessibility permission for your terminal (`System Events` automation).
