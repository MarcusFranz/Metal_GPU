package com.marcusfranz.metalgpu;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.Range;

@ConfigGroup("metalgpu")
public interface MetalGpuConfig extends Config
{
	@ConfigItem(
		keyName = "nativeLibPath",
		name = "Native Library Path",
		description = "Optional absolute path to librunelite_metal.dylib. Leave blank to auto-detect dev path or use java.library.path",
		hidden = true
	)
	default String nativeLibPath()
	{
		return "";
	}

	@ConfigItem(
		keyName = "strictAppleSilicon",
		name = "Strict Apple Silicon",
		description = "Disable plugin automatically unless running on macOS arm64",
		hidden = true
	)
	default boolean strictAppleSilicon()
	{
		return true;
	}

	@ConfigItem(
		keyName = "rendererTakeoverEnabled",
		name = "Enable Metal Renderer",
		description = "Use the Metal renderer for scene presentation",
		position = 0
	)
	default boolean rendererTakeoverEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "terrainPreviewEnabled",
		name = "Terrain preview",
		description = "Render a terrain-only scene preview from scene tile heights when renderer takeover is enabled",
		hidden = true
	)
	default boolean terrainPreviewEnabled()
	{
		return false;
	}

	@ConfigItem(
		keyName = "nativeTerrainSceneEnabled",
		name = "Render Native 3D Scene",
		description = "Render the world directly in Metal instead of software-buffer fallback",
		position = 1
	)
	default boolean nativeTerrainSceneEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativeTerrainTilesEnabled",
		name = "Native terrain tiles",
		description = "Render terrain tile geometry in the native scene pass (disable to isolate object pass behavior)",
		hidden = true
	)
	default boolean nativeTerrainTilesEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativeTopDownFallbackEnabled",
		name = "Top-down fallback mesh",
		description = "Allow top-down fallback when projected native terrain build fails",
		hidden = true
	)
	default boolean nativeTopDownFallbackEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativeObjectsEnabled",
		name = "Render World Objects",
		description = "Render static world objects (walls, game objects, decor, ground objects) in the native scene pass",
		position = 2
	)
	default boolean nativeObjectsEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativeRoofObjectsEnabled",
		name = "Native roof objects",
		description = "Include one level of upper-plane static objects to restore roof/building-top geometry",
		hidden = true
	)
	default boolean nativeRoofObjectsEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativeDynamicEntitiesEnabled",
		name = "Render Players and NPCs",
		description = "Render dynamic entities (players and NPCs) in the native scene pass",
		position = 3
	)
	default boolean nativeDynamicEntitiesEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativePlayerEntitiesEnabled",
		name = "Native players",
		description = "Include player models in native dynamic entity pass",
		hidden = true
	)
	default boolean nativePlayerEntitiesEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativeNpcEntitiesEnabled",
		name = "Native NPCs",
		description = "Include NPC models in native dynamic entity pass",
		hidden = true
	)
	default boolean nativeNpcEntitiesEnabled()
	{
		return true;
	}

	@Range(
		min = 10000,
		max = 300000
	)
	@ConfigItem(
		keyName = "nativeStaticObjectTriangleBudget",
		name = "Static object triangle budget",
		description = "Maximum static-object triangles built per frame (lower improves FPS, higher shows more objects)",
		hidden = true
	)
	default int nativeStaticObjectTriangleBudget()
	{
		return 120000;
	}

	@Range(
		min = 5000,
		max = 200000
	)
	@ConfigItem(
		keyName = "nativeDynamicEntityTriangleBudget",
		name = "Dynamic entity triangle budget",
		description = "Maximum dynamic entity triangles built per frame (players + NPCs)",
		hidden = true
	)
	default int nativeDynamicEntityTriangleBudget()
	{
		return 60000;
	}

	@Range(
		min = 8,
		max = 104
	)
	@ConfigItem(
		keyName = "nativeSceneCullRadiusTiles",
		name = "Terrain cull radius (tiles)",
		description = "Tile radius around camera focus used for native terrain mesh generation",
		hidden = true
	)
	default int nativeSceneCullRadiusTiles()
	{
		return 42;
	}

	@Range(
		min = 0,
		max = 48
	)
	@ConfigItem(
		keyName = "nativeObjectCullRadiusBonusTiles",
		name = "Object cull bonus (tiles)",
		description = "Additional cull radius used for native static objects beyond terrain cull radius",
		hidden = true
	)
	default int nativeObjectCullRadiusBonusTiles()
	{
		return 16;
	}

	@ConfigItem(
		keyName = "nativeTextureSamplingEnabled",
		name = "Use Textures",
		description = "Sample terrain and object textures in native rendering",
		position = 4
	)
	default boolean nativeTextureSamplingEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativeRelightingEnabled",
		name = "Experimental relighting",
		description = "Apply extra directional relighting on top of vanilla baked shading",
		hidden = true
	)
	default boolean nativeLightingEnabled()
	{
		return false;
	}

	@Range(
		min = 0,
		max = 200
	)
	@ConfigItem(
		keyName = "nativeAmbientLightPercent",
		name = "Ambient light (%)",
		description = "Base ambient light level for native lighting (higher = brighter shadows)",
		hidden = true
	)
	default int nativeAmbientLightPercent()
	{
		return 65;
	}

	@Range(
		min = 0,
		max = 200
	)
	@ConfigItem(
		keyName = "nativeDiffuseLightPercent",
		name = "Diffuse light (%)",
		description = "Directional light strength for native lighting (higher = stronger highlights)",
		hidden = true
	)
	default int nativeDiffuseLightPercent()
	{
		return 85;
	}

	@ConfigItem(
		keyName = "nativeSceneTransitionGraceEnabled",
		name = "Native scene transition grace",
		description = "Reuse last valid native scene for a short transition window in transient states",
		hidden = true
	)
	default boolean nativeSceneTransitionGraceEnabled()
	{
		return true;
	}

	@Range(
		min = 0,
		max = 2000
	)
	@ConfigItem(
		keyName = "nativeSceneTransitionGraceMs",
		name = "Native scene transition grace (ms)",
		description = "Grace-window duration for transient state rebuild gaps",
		hidden = true
	)
	default int nativeSceneTransitionGraceMs()
	{
		return 350;
	}

	@Range(
		min = 0,
		max = 600
	)
	@ConfigItem(
		keyName = "nativeSceneWarmupFrames",
		name = "Native scene warmup frames",
		description = "Number of frames to keep static-object budget boosted after startup or scene swap",
		hidden = true
	)
	default int nativeSceneWarmupFrames()
	{
		return 120;
	}

	@Range(
		min = 100,
		max = 300
	)
	@ConfigItem(
		keyName = "nativeSceneWarmupStaticBudgetMultiplierPercent",
		name = "Native scene warmup static budget multiplier (%)",
		description = "Multiply static object triangle budget by this percent during warmup",
		hidden = true
	)
	default int nativeSceneWarmupStaticBudgetMultiplierPercent()
	{
		return 150;
	}

	@ConfigItem(
		keyName = "nativeStaticObjectZoneCacheFullRebuildEnabled",
		name = "Native zone cache full rebuild",
		description = "Force static-object full rebuild for safety instead of zone cache reuse",
		hidden = true
	)
	default boolean nativeStaticObjectZoneCacheFullRebuildEnabled()
	{
		return false;
	}

	@ConfigItem(
		keyName = "nativeHardwareRayTracingEnabled",
		name = "Hardware ray tracing (debug)",
		description = "Experimental debug view: replaces raster shading with hardware RT hit visualization",
		hidden = true
	)
	default boolean nativeHardwareRayTracingEnabled()
	{
		return false;
	}

	@ConfigItem(
		keyName = "nativeDepthTestEnabled",
		name = "Native depth test",
		description = "Enable depth buffer testing for native scene rendering",
		hidden = true
	)
	default boolean nativeDepthTestEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativeAlphaPassEnabled",
		name = "Native alpha pass",
		description = "Run alpha-blended terrain/object pass (disable to debug occlusion/fill issues)",
		hidden = true
	)
	default boolean nativeAlphaPassEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "nativeUiKeyBlackCompositeEnabled",
		name = "UI key-black composite",
		description = "Fallback/debug toggle: treat black UI pixels as transparent over native scene",
		hidden = true
	)
	default boolean nativeUiKeyBlackCompositeEnabled()
	{
		return false;
	}

	@ConfigItem(
		keyName = "nativeSortedNoDepthDepthWritebackEnabled",
		name = "Native sorted-no-depth depth writeback",
		description = "Enable depth-only second pass for SORTED_NO_DEPTH dynamic geometry to match upstream sorted behavior",
		hidden = true
	)
	default boolean nativeSortedNoDepthDepthWritebackEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "experimentalGpuCallbackFlagsEnabled",
		name = "Experimental GPU callback flags",
		description = "Experimental: enable GPU/ZBUF callback flags during native callback passthrough",
		hidden = true
	)
	default boolean experimentalGpuCallbackFlagsEnabled()
	{
		return false;
	}

	@ConfigItem(
		keyName = "softwareSceneBaselineEnabled",
		name = "Software scene baseline",
		description = "Present RuneLite's software-rendered game buffer via Metal (scene-first baseline)",
		hidden = true
	)
	default boolean softwareSceneBaselineEnabled()
	{
		return false;
	}

	@ConfigItem(
		keyName = "sceneTestTriangleEnabled",
		name = "Scene test triangle",
		description = "Render a native Metal test triangle before UI blit",
		hidden = true
	)
	default boolean sceneTestTriangleEnabled()
	{
		return false;
	}

	@ConfigItem(
		keyName = "uiBlitEnabled",
		name = "Enable UI blit",
		description = "Allow native int[] pixel uploads (used by software scene baseline and overlays)",
		hidden = true
	)
	default boolean uiBlitEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "useStagedUiUpload",
		name = "Use staged UI upload",
		description = "Use triple-buffered staging + blit for UI texture uploads",
		hidden = true
	)
	default boolean useStagedUiUpload()
	{
		return true;
	}

	@Range(
		min = 25,
		max = 200
	)
	@ConfigItem(
		keyName = "projectedTerrainResolutionPercent",
		name = "Projected terrain resolution (%)",
		description = "Resolution scale for projected terrain preview (lower = higher FPS, higher = sharper)",
		hidden = true
	)
	default int projectedTerrainResolutionPercent()
	{
		return 50;
	}

	@ConfigItem(
		keyName = "proofOverlayEnabled",
		name = "Proof overlay",
		description = "Draw a high-contrast animated overlay so it is obvious Metal takeover is active",
		hidden = true
	)
	default boolean proofOverlayEnabled()
	{
		return false;
	}

	@ConfigItem(
		keyName = "performanceOverlayEnabled",
		name = "Show Performance Overlay",
		description = "Show FPS and frame timing metrics",
		position = 6
	)
	default boolean performanceOverlayEnabled()
	{
		return true;
	}

	@ConfigItem(
		keyName = "framePacingMode",
		name = "Frame pacing",
		description = "Choose whether Metal presentation follows monitor refresh or runs uncapped",
		position = 7
	)
	default MetalFramePacingMode framePacingMode()
	{
		return MetalFramePacingMode.FOLLOW_DISPLAY;
	}

	@ConfigItem(
		keyName = "solidColorVisibilityTestEnabled",
		name = "Solid color visibility test",
		description = "Force a flashing full-screen clear color (no UI/scene upload) to validate layer visibility",
		hidden = true
	)
	default boolean solidColorVisibilityTestEnabled()
	{
		return false;
	}
}
