# Metal Parity Implementation Plan (Bite-Sized)

Upstream reference target: `5413f571459d03ae9e100039acf4ca96fc75dc7a`  
Workspace: `/Users/marcus/code/runelite-metal`

## Execution Protocol For A Smaller/Faster Model

1. Execute exactly one chunk at a time.
2. Edit only the files listed for that chunk.
3. Run validation commands after each chunk.
4. Commit each chunk separately.
5. If validation fails, fix only that chunk before moving on.
6. Keep behavior-changing chunks behind config toggles until validated.
7. Stop and report if callback behavior is different than expected.

## Baseline Validation Scenarios (Reuse For Every Phase)

1. Scenario A: login + idle in a normal city area with UI open.
2. Scenario B: stand near transparent content (water, foliage, fences).
3. Scenario C: crowded area with many players and NPCs.
4. Scenario D: force map transition (teleport or region change) and observe frame spikes.
5. Capture from existing overlay metrics: draw FPS, present FPS, source build ms, native scene ms, UI upload ms.

---

## Phase 0: Preflight

### Chunk 0.1 (30 min) - Discover Build Commands

Files: none

Steps:

1. Run `cd /Users/marcus/code/runelite-metal`.
2. Run `./gradlew tasks --all | rg -i "compile|test|native|metal"`.
3. Identify one Java compile command and one native build command.
4. Save discovered commands in notes for later chunks.

Validation:

```bash
cd /Users/marcus/code/runelite-metal
./gradlew -q help
```

Done when: you know the exact compile and build commands for this repo.

### Chunk 0.2 (30 min) - Branch And Checkpoint

Files: none

Steps:

1. Create branch `codex/metal-parity-plan-impl`.
2. Run `git status` to confirm clean or known-dirty state.
3. Record current baseline metrics from scenarios A-D (no code changes yet).

Validation:

```bash
cd /Users/marcus/code/runelite-metal
git checkout -b codex/metal-parity-plan-impl
git status --short
```

Done when: branch exists and baseline numbers are captured.

---

## Phase 1: P0 Quick Wins (Safe, High Impact)

### Chunk 1.1 (20 min) - Disable Key-Black Composite By Default

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuConfig.java`

Steps:

1. Change `nativeUiKeyBlackCompositeEnabled()` default return from `true` to `false`.
2. Update its description to clearly mark it as debug or fallback behavior.
3. Leave option available (do not remove setting).

Validation:

```bash
cd /Users/marcus/code/runelite-metal
./gradlew compileJava
```

Done when: config compiles and default is off.

### Chunk 1.2 (30 min) - Remove Overlay Suppression Mismatch

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`

Steps:

1. Find `effectiveOverlayColor` logic near `controller.onDrawFrame(...)`.
2. Stop forcing overlay color to zero when scene or UI payload exists.
3. Pass the incoming `overlayColor` directly, except existing explicit solid-color test mode.
4. Keep logging unchanged.

Validation:

```bash
cd /Users/marcus/code/runelite-metal
./gradlew compileJava
```

Done when: overlay color path matches upstream semantics.

### Chunk 1.3 (45 min) - Stop Blocking CPU On Mipmap Generation

Files:

1. `/Users/marcus/code/runelite-metal/native/src/metal_bridge_stub.mm`

Steps:

1. Locate `UploadSceneTerrainTextureAtlas`.
2. Remove `waitUntilCompleted` synchronization point.
3. First pass safety: only do this if mip generation is encoded on a command path that is guaranteed to complete before sampling.
4. If guarantee is unclear, add a temporary TODO and keep behavior unchanged, then execute Chunk 1.4 first.

Validation:

1. Build native target using discovered command.
2. Run scenario A and B for visual correctness.

Done when: no blocking wait on atlas upload path.

### Chunk 1.4 (60 min) - Make Atlas Mipmap Generation Frame-Safe

Files:

1. `/Users/marcus/code/runelite-metal/native/src/metal_bridge_stub.mm`

Steps:

1. If Chunk 1.3 could not safely remove wait, plumb active frame `MTLCommandBuffer` into terrain atlas upload path.
2. Encode mipmap generation in that same frame command buffer.
3. Remove any separate blocking blit command buffer plus wait.
4. Keep fallback logging if mip generation cannot be encoded.

Validation:

1. Native build.
2. Scenario B and D visual check.

Done when: mip generation is non-blocking and race-safe.

### Chunk 1.5 (30 min) - Decouple Depth Resource Teardown From Vertex Buffer Growth

Files:

1. `/Users/marcus/code/runelite-metal/native/src/metal_bridge_stub.mm`

Steps:

1. In `EnsureSceneTerrainVertexBuffer`, remove logic that destroys depth texture and stencil resources.
2. Keep depth lifecycle only in `EnsureSceneDepthResources` and resize-dependent paths.
3. Confirm no stale pointer usage after buffer resize.

Validation:

1. Native build.
2. Scenario C and D with resize events.

Done when: vertex buffer resize does not recreate depth resources.

### Chunk 1.6 (30 min) - Quick-Win Regression Pass

Files: none

Steps:

1. Run scenarios A-D.
2. Compare with Phase 0 baseline for UI holes and frame spikes.
3. Document deltas before moving to callback parity phase.

Validation:

```bash
cd /Users/marcus/code/runelite-metal
git status --short
```

Done when: no new artifact regressions were introduced.

---

## Phase 2: Callback And Lifecycle Parity Foundation

### Chunk 2.1 (45 min) - Add Callback Probe Instrumentation

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`

Steps:

1. Override missing DrawCallbacks methods used by upstream GPU path: `preSceneDraw`, `drawPass`, `drawZoneOpaque`, `drawZoneAlpha`, `drawDynamic`, `drawTemp`, `invalidateZone`.
2. Add lightweight counters only (no behavior changes yet).
3. Emit throttled summary log every N frames.

Validation:

```bash
cd /Users/marcus/code/runelite-metal
./gradlew compileJava
```

Done when: you can see which callbacks actually fire in current takeover mode.

### Chunk 2.2 (30 min) - Callback Reality Check Gate

Files: none

Steps:

1. Run scenarios A-D.
2. Record whether each callback fires.
3. Decision gate:
   1. If callbacks fire: continue with current mode.
   2. If callbacks do not fire: add a temporary config-controlled experimental GPU flag mode in next chunk.

Validation: runtime logs show callback hit counts.

Done when: callback availability is known (this is an uncertainty check).

### Chunk 2.3 (60 min) - Implement Zone Invalidation Data Model

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`

Steps:

1. Add a zone key struct or packed key for `(worldViewId, plane, zx, zz)`.
2. Add dirty-zone set.
3. Implement `invalidateZone(...)` to mark dirty zones.
4. Implement scene generation increment on `swapScene(...)` instead of no-op.
5. Keep existing full rebuild as fallback.

Validation:

```bash
cd /Users/marcus/code/runelite-metal
./gradlew compileJava
```

Done when: dirty zones are tracked and scene swaps are observable in state.

### Chunk 2.3b (75 min) - Stabilize Transition Flicker (Area Change + Plugin Re-enable)

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`
2. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuConfig.java` (optional hidden tuning toggles)

Why this chunk exists:

1. Runtime logs on `2026-02-15` showed visible transition fallback: `UI-only fallback active (native scene unavailable for current state)` with temporary `sceneVtx=0` and `build=0.0`.
2. Runtime logs also showed repeated static object cap events during area churn (`Native static object triangle cap reached (120000)`), which can produce object pop/flicker while rebuilding.

Steps:

1. Add a short scene-source grace window for transition states (for example, region load or plugin restart) so we do not immediately drop to UI-only fallback when a valid native scene was available in the previous frames.
2. Retain and reuse the last valid native scene payload during the grace window only.
3. Expire gracefully to existing fallback behavior if new scene data does not arrive in time.
4. Add startup/scene-swap warmup behavior for static-object build budget to reduce one-shot pop-in during region transitions.
5. Keep all new behavior behind hidden config toggles or narrowly scoped guards so rollback is easy.
6. Add throttled logs for grace-window entry/exit and warmup budget usage.

Validation:

1. Compile.
2. Scenario D (teleport/region change): verify reduced visible flicker and fewer abrupt object pops.
3. Disable + re-enable plugin in-session: verify no strong flash/drop to empty scene during startup handoff.
4. Confirm fallback still works if scene data remains unavailable beyond grace timeout.

Done when: transition flicker is reduced without removing safety fallback paths.

### Chunk 2.4 (90 min) - Introduce Zone Cache Container

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`

Steps:

1. Add cache map from zone key to prebuilt mesh segments.
2. Store segment metadata: vertex start, vertex count, build revision.
3. On frame build, reuse cached zones when not dirty.
4. Rebuild only dirty zones and update cache entries.
5. Keep one config flag to force full rebuild for safety fallback.

Validation:

1. Compile.
2. Scenario D map transition should rebuild subset or full by fallback without crashes.

Done when: non-dirty zones are reused.

### Chunk 2.5 (75 min) - Wire Static Object Rebuild By Dirty Zone

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`

Steps:

1. Split static object build path to accept a zone scope.
2. Rebuild static objects only for dirty zones.
3. Keep triangle budget behavior unchanged.
4. Preserve roof-object toggle behavior.

Validation:

1. Compile.
2. Scenario A and C visual parity on objects.

Done when: static object work scales with dirty zones.

### Chunk 2.6 (75 min) - Wire Dynamic And Temp Object Queues

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`

Steps:

1. Add queues for dynamic and temp draw records.
2. Populate queues from `drawDynamic` and `drawTemp` callbacks.
3. Merge queued records into entity mesh section during frame build.
4. Clear temp queues at alpha-pass boundary equivalent (or per-frame fallback if callback not available).

Validation:

1. Compile.
2. Scenario C entity motion and temporary objects.

Done when: dynamic and temp paths are callback-driven, not only scene scan-driven.

---

## Phase 3: Render Ordering And Compositing Parity

### Chunk 3.1 (90 min) - Align Sorted No-Depth Behavior To Upstream Intent

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`
2. `/Users/marcus/code/runelite-metal/native/src/metal_bridge_stub.mm`

Steps:

1. Keep segment markers for default dynamic vs `RENDERMODE_SORTED_NO_DEPTH`.
2. Ensure no-depth segment uses depth-test read-only behavior only for that segment.
3. Validate order with player-over-loc situations.
4. Keep fallback to old path behind temporary debug toggle.

Validation:

1. Java and native build.
2. Scenario C visual checks.

Done when: no-depth segment behavior matches expected upstream effect.

### Chunk 3.2 (120 min) - Alpha Ordering Parity Pass

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`
2. `/Users/marcus/code/runelite-metal/native/src/metal_bridge_stub.mm`

Steps:

1. Add zone-local alpha ordering pass approximation, matching upstream zone alpha intent.
2. Keep opaque pass strict and alpha pass separated.
3. Remove heuristics that cause obvious over or under draw artifacts where possible.
4. Validate in transparent-heavy scenes.

Validation:

1. Build all.
2. Scenario B artifact inspection.

Done when: transparency artifacts are reduced and stable.

### Chunk 3.3 (45 min) - Compositing Parity Cleanup

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuConfig.java`
2. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`

Steps:

1. Keep key-black composite as explicit debug option only.
2. Confirm default UI composite path behaves like upstream full UI alpha blend.
3. Update setting labels to avoid user confusion.

Validation:

```bash
cd /Users/marcus/code/runelite-metal
./gradlew compileJava
```

Done when: default composition is non-keyed and artifact-free.

---

## Phase 4: Apple Silicon Performance Optimization Chunks

### Chunk 4.1 (90 min) - Split Opaque And Alpha Terrain Pipeline States

Files:

1. `/Users/marcus/code/runelite-metal/native/src/metal_bridge_stub.mm`

Steps:

1. Create separate pipeline state for opaque terrain with blending disabled.
2. Keep alpha pipeline with existing blending settings.
3. Select pipeline based on `alphaPass` flag.
4. Verify output parity first, then measure timing.

Validation:

1. Native build.
2. Scenario A, B, and C timing comparison.

Done when: opaque pass no longer pays blend cost.

### Chunk 4.2 (120 min) - Staged Private Scene Vertex Uploads

Files:

1. `/Users/marcus/code/runelite-metal/native/src/metal_bridge_stub.mm`

Steps:

1. Add shared staging buffers for scene vertices.
2. Create private GPU vertex buffer for draw consumption.
3. Blit staging to private each frame (or dirty-region when available).
4. Keep old shared path behind emergency fallback flag.

Validation:

1. Native build.
2. Scenario C perf and correctness.

Done when: default scene vertex draw uses private buffer path.

### Chunk 4.3 (120 min) - Reduce JNI Critical Pressure

Files:

1. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/MetalGpuPlugin.java`
2. `/Users/marcus/code/runelite-metal/native/src/metal_bridge_stub.mm`
3. `/Users/marcus/code/runelite-metal/src/main/java/com/marcusfranz/metalgpu/backend/metal/MetalBridge.java`

Steps:

1. Introduce direct or ring buffer API for scene vertex payload.
2. Replace per-frame array critical plus memcpy path for large scene payloads.
3. Keep camera params small path unchanged initially.
4. Validate GC and frame stability.

Validation:

1. Java and native build.
2. Scenario C long run.

Done when: large JNI array critical sections are removed from hot path.

### Chunk 4.4 (45 min) - Final Perf And Parity Report

Files:

1. `/Users/marcus/code/runelite-metal/docs/metal-parity-results.md` (new)

Steps:

1. Record before and after metrics for all scenarios.
2. Include visual artifact status for UI, alpha, and interaction.
3. List remaining mismatches and next actions.

Validation: report exists and references measured data.

Done when: project has a concrete closure report.

---

## Commit Strategy (One Commit Per Chunk)

1. `P0: disable key-black default`
2. `P0: restore overlay color semantics`
3. `P0: remove blocking terrain mip wait`
4. `Parity: add callback probe counters`
5. `Parity: add zone invalidation tracking`
6. `Parity: stabilize transition flicker path`
7. `Parity: add zone cache and dirty rebuild`
8. `Parity: dynamic/temp callback path`
9. `Parity: sorted-no-depth behavior alignment`
10. `Perf: split opaque/alpha terrain pipelines`
11. `Perf: private scene vertex upload path`

---

## Known Uncertainties To Resolve Early

1. Whether non-`draw` DrawCallbacks require experimental GPU flags in takeover mode (`GPU|ZBUF`) for reliable firing.
2. Exact native build command in this repo.
3. Whether atlas mip generation can be safely moved to active frame command buffer without sampling hazards.
4. Acceptable grace-window duration to hide transition flicker without masking real scene source failures.
