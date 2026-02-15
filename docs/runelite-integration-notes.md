# RuneLite Integration Notes

The initial integration is now wired.

Current flow:

1. `MetalGpuPlugin.startUp()`
- Checks Apple Silicon runtime constraints.
- Optionally sets `runelite.metal.native.path`.
- Computes canvas pixel metrics from AWT transform (HiDPI-aware).
- Starts `MetalPluginController` with `Canvas` + pixel dimensions + scale.
- Registers DrawCallbacks and GPU flags.

2. `MetalGpuPlugin.draw(int overlayColor)`
- Detects canvas resize (pixel dimensions) and forwards resize events.
- Forwards per-frame draw call to backend.

3. `MetalGpuPlugin.shutDown()`
- Clears draw callbacks and GPU flags.
- Stops backend controller and resets canvas.

This is still a PoC boundary; rendering correctness depends on upcoming native Metal implementation.
