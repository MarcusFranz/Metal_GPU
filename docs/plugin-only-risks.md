# Plugin-only Risks (Metal Backend)

## Why this matters

A plugin-only requirement keeps distribution simple for users, but it increases technical risk for native rendering because the surface/context plumbing may require host-client cooperation.
It also conflicts with Plugin Hub policy constraints for JNI-backed plugins.

## Primary risks

1. Surface ownership mismatch
- Metal may need a native view/layer lifecycle that is awkward to manage from plugin boundaries alone.

2. Native loading constraints
- Plugin packaging and native library extraction/loading can conflict with runtime expectations.

3. Event/thread ownership
- Rendering calls need to run on safe threads for both RuneLite and Metal.

4. Compatibility with existing draw lifecycle
- DrawCallbacks sequence may not expose all hooks needed for robust Metal swap/present behavior.

## Mitigation strategy

1. Keep backend abstraction strict
- Java plugin layer talks only to `RenderBackend` interface.

2. Fail fast with clear diagnostics
- Reject unsupported runtime conditions early.

3. Build PoC before feature port
- Prove initialize/resize/present/teardown first (M1) before scene parity work.

4. Keep fork fallback documented
- If plugin-only is hard-blocked by surface APIs, document exact blocker and smallest required host change.
