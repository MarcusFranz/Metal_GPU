package com.marcusfranz.metalgpu;

import com.google.inject.Provides;
import java.awt.Canvas;
import java.awt.Container;
import java.awt.GraphicsConfiguration;
import java.awt.Insets;
import java.awt.Window;
import java.awt.geom.AffineTransform;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import com.marcusfranz.metalgpu.backend.MetalPluginController;
import com.marcusfranz.metalgpu.backend.RenderBackendException;
import net.runelite.api.Actor;
import net.runelite.api.BufferProvider;
import net.runelite.api.Client;
import net.runelite.api.MenuAction;
import net.runelite.api.DecorativeObject;
import net.runelite.api.DynamicObject;
import net.runelite.api.GameState;
import net.runelite.api.GameObject;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.GroundObject;
import net.runelite.api.Model;
import net.runelite.api.NPC;
import net.runelite.api.Point;
import net.runelite.api.Perspective;
import net.runelite.api.Projection;
import net.runelite.api.Player;
import net.runelite.api.Renderable;
import net.runelite.api.Scene;
import net.runelite.api.SceneTileModel;
import net.runelite.api.SceneTilePaint;
import net.runelite.api.TextureProvider;
import net.runelite.api.Tile;
import net.runelite.api.TileObject;
import net.runelite.api.WallObject;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.hooks.DrawCallbacks;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.plugins.PluginInstantiationException;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.PluginManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.ui.overlay.OverlayManager;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Slf4j
@PluginDescriptor(
	name = "Metal GPU",
	description = "Experimental Metal backend for Apple Silicon",
	tags = {"gpu", "metal", "macos", "apple"},
	conflicts = "GPU,117 HD",
	loadInSafeMode = false
)
public class MetalGpuPlugin extends Plugin implements DrawCallbacks
{
	private static final long FRAME_ERROR_LOG_THROTTLE_NS = TimeUnit.SECONDS.toNanos(5);
	private static final long STARTUP_RETRY_LOG_THROTTLE_NS = TimeUnit.SECONDS.toNanos(3);
	private static final long TERRAIN_PREVIEW_LOG_THROTTLE_NS = TimeUnit.SECONDS.toNanos(5);
	private static final long CONFLICT_ENFORCE_THROTTLE_NS = TimeUnit.SECONDS.toNanos(5);
	private static final long PRESENT_METRIC_POLL_NS = TimeUnit.MILLISECONDS.toNanos(250);
	private static final long ROOF_VISIBILITY_LOG_THROTTLE_NS = TimeUnit.SECONDS.toNanos(5);
	private static final int TAKEOVER_FPS_TARGET_MAX = 999;
	private static final int TERRAIN_PREVIEW_MARKER_RADIUS = 1;
	private static final int PROJECTED_TERRAIN_SCALE_MIN_PERCENT = 25;
	private static final int PROJECTED_TERRAIN_SCALE_MAX_PERCENT = 200;
	private static final int PROJECTED_TERRAIN_MIN_DIMENSION = 192;
	private static final int PROJECTED_TERRAIN_MAX_DIMENSION = 2048;
	private static final int PROJECTED_POINT_RADIUS_PX = 1;
	private static final int DEFAULT_NATIVE_SCENE_CULL_RADIUS_TILES = 42;
	private static final int MIN_NATIVE_SCENE_CULL_RADIUS_TILES = 8;
	private static final int MAX_NATIVE_SCENE_CULL_RADIUS_TILES = Perspective.SCENE_SIZE;
	private static final int DEFAULT_NATIVE_SCENE_OBJECT_CULL_RADIUS_BONUS_TILES = 16;
	private static final int MIN_NATIVE_SCENE_OBJECT_CULL_RADIUS_BONUS_TILES = 0;
	private static final int MAX_NATIVE_SCENE_OBJECT_CULL_RADIUS_BONUS_TILES = 48;
	private static final int NATIVE_TERRAIN_VIEWPORT_GUARD_BAND_PX = 256;
	private static final int NATIVE_TERRAIN_VERTEX_FLOATS = 11; // localX, localY, worldZ, u, v, textureSlot, depthBias, r, g, b, a
	private static final int NATIVE_SCENE_CULL_PITCH_BOOST_START = 256;
	private static final int NATIVE_SCENE_CULL_PITCH_BOOST_DIVISOR = 8;
	private static final int NATIVE_SCENE_CULL_PITCH_BOOST_MAX = 16;
	private static final int NATIVE_SCENE_CULL_VIEWPORT_BOOST_START_PX = 2000;
	private static final int NATIVE_SCENE_CULL_VIEWPORT_BOOST_DIVISOR_PX = 300;
	private static final int NATIVE_SCENE_CULL_VIEWPORT_BOOST_MAX = 8;
	private static final float NATIVE_SCENE_DEPTH_NEAR = 1f;
	private static final float NATIVE_SCENE_DEPTH_SCALE = 24000f;
	private static final float NATIVE_SCENE_PROJECTION_NEAR_CLIP = 50f;
	private static final int DEFAULT_STATIC_OBJECT_TRIANGLES_PER_FRAME = 120000;
	private static final int MIN_STATIC_OBJECT_TRIANGLES_PER_FRAME = 10000;
	private static final int MAX_STATIC_OBJECT_TRIANGLES_PER_FRAME = 300000;
	private static final int DEFAULT_DYNAMIC_ENTITY_TRIANGLES_PER_FRAME = 60000;
	private static final int MIN_DYNAMIC_ENTITY_TRIANGLES_PER_FRAME = 5000;
	private static final int MAX_DYNAMIC_ENTITY_TRIANGLES_PER_FRAME = 200000;
	private static final int CALLBACK_SUMMARY_LOG_INTERVAL_FRAMES = 120;
	private static final long SCENE_STATE_LOG_THROTTLE_NS = TimeUnit.SECONDS.toNanos(5);
	private static final int NATIVE_SCENE_OBJECT_ZONE_SIZE = 8;
	private static final int TERRAIN_TEXTURE_SLICE_SIZE = 64;
	private static final int MAX_TERRAIN_TEXTURE_SLOTS = 128;
	private static final float NATIVE_LIGHT_DIR_X = -0.33f;
	private static final float NATIVE_LIGHT_DIR_Y = 0.74f;
	private static final float NATIVE_LIGHT_DIR_Z = -0.58f;

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private PluginManager pluginManager;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private MetalGpuPerformanceOverlay performanceOverlay;

	@Inject
	private MetalGpuConfig config;

	private final MetalPluginController controller = new MetalPluginController();
	private boolean rendererTakeoverActive;
	private boolean startupRequested;
	private boolean running;
	private int lastWidth = -1;
	private int lastHeight = -1;
	private float lastScaleX = Float.NaN;
	private float lastScaleY = Float.NaN;
	private int lastInsetOffsetX = Integer.MIN_VALUE;
	private int lastInsetOffsetY = Integer.MIN_VALUE;
	private long startupStartNanos;
	private long nextStartupRetryLogNanos;
	private long nextFrameErrorLogNanos;
	private long nextConflictEnforceNanos;
	private long nextPresentMetricPollNanos;
	private long perfLastFrameNanos;
	private long perfWindowStartNanos;
	private int perfFramesInWindow;
	private volatile double perfSmoothedFrameMs;
	private volatile double perfMeasuredFps;
	private volatile double perfPresentSmoothedFrameMs;
	private volatile double perfPresentMeasuredFps;
	private volatile double perfSourceBuildMs;
	private volatile double perfSourceTerrainBuildMs;
	private volatile double perfSourceObjectBuildMs;
	private volatile double perfSourceEntityBuildMs;
	private volatile double perfSubmitMs;
	private volatile double perfNativeFrameMs;
	private volatile double perfNativeSceneMs;
	private volatile double perfNativeUiUploadMs;
	private volatile double perfNativeUiDrawMs;
	private volatile int perfSceneVertexCount;
	private volatile int perfSceneTerrainTriangleCount;
	private volatile int perfSceneObjectTriangleCount;
	private volatile int perfSceneObjectModelCount;
	private volatile int perfSceneEntityTriangleCount;
	private volatile int perfSceneEntityModelCount;
	private volatile int perfScenePlayerEntityCount;
	private volatile int perfSceneNpcEntityCount;
	private volatile int perfSceneTextureSliceCount;
	private MetalFramePacingMode appliedFramePacingMode;
	private int suppressedFrameErrors;
	private boolean loggedFirstDraw;
	private boolean loggedFirstUiSample;
	private boolean loggedUiBlitDisabledNotice;
	private boolean loggedTerrainPreviewNotice;
	private boolean loggedNativeTerrainNotice;
	private boolean loggedNativeTerrainOffsetFallbackNotice;
	private boolean loggedNativeTerrainTopDownFallbackNotice;
	private boolean loggedNativeTerrainTextureNotice;
	private boolean loggedNativeTerrainUvTextureNotice;
	private boolean loggedNativeTerrainTextureAtlasFullNotice;
	private boolean loggedNativeTerrainTextureSamplingDisabledNotice;
	private boolean loggedNativeStaticObjectsNotice;
	private boolean loggedNativeStaticObjectCapNotice;
	private boolean loggedNativeDynamicEntitiesNotice;
	private boolean loggedNativeDynamicEntityCapNotice;
	private boolean loggedNativeHardwareRayTracingNotice;
	private boolean loggedUiOnlyFallbackNotice;
	private boolean loggedSoftwareSceneNotice;
	private boolean loggedProofOverlayNotice;
	private boolean loggedSolidColorTestNotice;
	private boolean loggedStartupEnvOverrides;
	private boolean preSceneVisibleTilesAvailable;
	private Set<Integer> preSceneVisibleTiles = Collections.emptySet();
	private long preSceneDrawCallbackCount;
	private long drawPassCallbackCount;
	private long drawZoneOpaqueCallbackCount;
	private long drawZoneAlphaCallbackCount;
	private long drawDynamicCallbackCount;
	private long drawDynamicWithFlagCallbackCount;
	private long drawTempCallbackCount;
	private long invalidateZoneCallbackCount;
	private long menuWalkInteractionCount;
	private long nextSceneStateLogNanos;
	private int callbackFlags;
	private int sceneGeneration;
	private boolean sceneSwapDirtyRebuildRequested;
	private boolean fullRebuildFallbackUsedThisFrame;
	private long lastNativeScenePayloadNanos;
	private boolean hasNativeScenePayload;
	private int nativeSceneWarmupFramesRemaining;
	private boolean nativeSceneTransitionGraceActive;
	private final Set<Long> dirtyZones = new HashSet<>();
	private final HashMap<Long, Integer> dirtyZoneGeneration = new HashMap<>();
	private final HashMap<Long, NativeStaticObjectZoneCacheEntry> nativeStaticObjectZoneCache = new HashMap<>();
	private float[] nativeStaticObjectZoneCacheVertices = new float[0];
	private int nativeStaticObjectZoneCacheVertexCount;
	private int nativeStaticObjectZoneCacheReusedThisFrame;
	private int nativeStaticObjectZoneCacheRebuiltThisFrame;
	private int emittedRoofTriangles;
	private int skippedRoofTriangles;
	private boolean roofFallbackDisabled;
	private long nextSceneTransitionLogNanos;
	private long nextNativeSceneWarmupLogNanos;
	private long nextNativeStaticObjectZoneCacheLogNanos;
	private long nextTerrainPreviewLogNanos;
	private long nextRoofVisibilityLogNanos;
	private long proofOverlayFrameCounter;
	private int[] terrainPreviewPixels = new int[Perspective.SCENE_SIZE * Perspective.SCENE_SIZE];
	private float[] terrainPreviewDepth = new float[Perspective.SCENE_SIZE * Perspective.SCENE_SIZE];
	private int terrainPreviewWidth = Perspective.SCENE_SIZE;
	private int terrainPreviewHeight = Perspective.SCENE_SIZE;
	private int[] proofOverlayPixels = new int[0];
	private int proofOverlayWidth;
	private int proofOverlayHeight;
	private int[] softwareScenePixels = new int[0];
	private int softwareSceneWidth;
	private int softwareSceneHeight;
	private float[] nativeTerrainVertices = new float[0];
	private int nativeTerrainVertexCount;
	private float[] nativeTerrainProjectedX = new float[0];
	private float[] nativeTerrainProjectedY = new float[0];
	private float[] nativeTerrainProjectedDepth = new float[0];
	private boolean[] nativeTerrainProjectedValid = new boolean[0];
	private float[] nativeTerrainColorR = new float[0];
	private float[] nativeTerrainColorG = new float[0];
	private float[] nativeTerrainColorB = new float[0];
	private final float[] nativeTerrainTileColorScratch = new float[12];
	private int[] nativeStaticObjectProjectedX = new int[0];
	private int[] nativeStaticObjectProjectedY = new int[0];
	private float[] nativeStaticObjectProjectedNdcX = new float[0];
	private float[] nativeStaticObjectProjectedNdcY = new float[0];
	private float[] nativeStaticObjectProjectedDepth = new float[0];
	private boolean[] nativeStaticObjectProjectedValid = new boolean[0];
	private float[] nativeDynamicProjectedScreenX = new float[0];
	private float[] nativeDynamicProjectedScreenY = new float[0];
	private int[] nativeDynamicVertexDepth = new int[0];
	private int[] nativeDynamicFaceOrder = new int[0];
	private int[] nativeDynamicFaceNext = new int[0];
	private int[] nativeDynamicFaceDistance10 = new int[0];
	private int[] nativeDynamicFaceDistance11 = new int[0];
	private final float[] nativeStaticObjectFaceUvScratch = new float[6];
	private final HashMap<Integer, Integer> nativeTerrainTextureSlotCache = new HashMap<>();
	private final HashMap<Integer, int[]> nativeTerrainTextureSliceCache = new HashMap<>();
	private final HashMap<Integer, Boolean> nativeTerrainTextureCutoutCache = new HashMap<>();
	private int[] nativeTerrainTextureAtlasPixels = new int[0];
	private int nativeTerrainTextureSliceCount;
	private int nativeTerrainTextureAtlasVersion = 1;
	private final float[] nativeSceneCameraParams = new float[16];
	private int nativeSceneDynamicVertexStart = -1;
	private int nativeSceneDynamicNoDepthVertexStart = -1;
	private Canvas takeoverCanvas;

	@Override
	protected void startUp()
	{
		if (config.strictAppleSilicon() && !isAppleSilicon())
		{
			log.warn("Metal GPU plugin requires macOS arm64 (Apple Silicon)");
			return;
		}

		overlayManager.add(performanceOverlay);

		String nativeLibPath = config.nativeLibPath().trim();
		if (!nativeLibPath.isEmpty())
		{
			System.setProperty("runelite.metal.native.path", nativeLibPath);
		}
		else
		{
			String devPath = resolveDevNativeLibPath();
			if (devPath != null)
			{
				System.setProperty("runelite.metal.native.path", devPath);
				log.info("Using detected native library path for dev run: {}", devPath);
			}
		}

		resetNativeTerrainTextureAtlas();
		appliedFramePacingMode = null;
		startupRequested = true;
		startupStartNanos = System.nanoTime();
		nextStartupRetryLogNanos = 0L;
		sceneGeneration = 0;
		nextSceneStateLogNanos = 0L;
		nextSceneTransitionLogNanos = 0L;
		nextNativeSceneWarmupLogNanos = 0L;
		nextNativeStaticObjectZoneCacheLogNanos = 0L;
		nextRoofVisibilityLogNanos = 0L;
		loggedStartupEnvOverrides = false;
		preSceneVisibleTilesAvailable = false;
		preSceneVisibleTiles = Collections.emptySet();
		callbackFlags = 0;
		menuWalkInteractionCount = 0L;
		dirtyZones.clear();
		dirtyZoneGeneration.clear();
		nativeStaticObjectZoneCache.clear();
		nativeStaticObjectZoneCacheVertexCount = 0;
		nativeStaticObjectZoneCacheReusedThisFrame = 0;
		nativeStaticObjectZoneCacheRebuiltThisFrame = 0;
		sceneSwapDirtyRebuildRequested = false;
		fullRebuildFallbackUsedThisFrame = false;
		hasNativeScenePayload = false;
		lastNativeScenePayloadNanos = 0L;
		nativeSceneWarmupFramesRemaining = 0;
		nativeSceneTransitionGraceActive = false;
		emittedRoofTriangles = 0;
		skippedRoofTriangles = 0;
		roofFallbackDisabled = false;
		clientThread.invoke(this::scheduleStartupAttempt);
	}

	@Override
	protected void shutDown()
	{
		startupRequested = false;
		overlayManager.remove(performanceOverlay);

		clientThread.invoke(() ->
		{
				if (rendererTakeoverActive)
				{
					if (takeoverCanvas != null)
					{
						takeoverCanvas.setIgnoreRepaint(false);
						takeoverCanvas = null;
					}
					client.setGpuFlags(0);
					client.setDrawCallbacks(null);
					client.setUnlockedFps(false);
					client.setUnlockedFpsTarget(0);
					client.resizeCanvas();
				}
			rendererTakeoverActive = false;
			controller.stop();
			running = false;
			lastWidth = -1;
			lastHeight = -1;
			lastScaleX = Float.NaN;
			lastScaleY = Float.NaN;
			lastInsetOffsetX = Integer.MIN_VALUE;
			lastInsetOffsetY = Integer.MIN_VALUE;
			startupStartNanos = 0L;
			nextStartupRetryLogNanos = 0L;
			nextFrameErrorLogNanos = 0L;
				nextTerrainPreviewLogNanos = 0L;
				nextPresentMetricPollNanos = 0L;
				perfLastFrameNanos = 0L;
				perfWindowStartNanos = 0L;
				perfFramesInWindow = 0;
				perfSmoothedFrameMs = 0d;
				perfMeasuredFps = 0d;
					perfPresentSmoothedFrameMs = 0d;
					perfPresentMeasuredFps = 0d;
					perfSourceBuildMs = 0d;
					perfSourceTerrainBuildMs = 0d;
					perfSourceObjectBuildMs = 0d;
					perfSubmitMs = 0d;
					perfNativeFrameMs = 0d;
					perfNativeSceneMs = 0d;
					perfNativeUiUploadMs = 0d;
					perfNativeUiDrawMs = 0d;
					perfSceneVertexCount = 0;
					perfSceneTerrainTriangleCount = 0;
					perfSceneObjectTriangleCount = 0;
					perfSceneObjectModelCount = 0;
					perfSceneTextureSliceCount = 0;
					sceneGeneration = 0;
					nextSceneStateLogNanos = 0L;
					nextSceneTransitionLogNanos = 0L;
					nextNativeSceneWarmupLogNanos = 0L;
					nextNativeStaticObjectZoneCacheLogNanos = 0L;
					nextRoofVisibilityLogNanos = 0L;
					preSceneVisibleTilesAvailable = false;
					preSceneVisibleTiles = Collections.emptySet();
					dirtyZones.clear();
					dirtyZoneGeneration.clear();
					nativeStaticObjectZoneCache.clear();
					nativeStaticObjectZoneCacheVertexCount = 0;
					nativeStaticObjectZoneCacheReusedThisFrame = 0;
					nativeStaticObjectZoneCacheRebuiltThisFrame = 0;
					sceneSwapDirtyRebuildRequested = false;
					fullRebuildFallbackUsedThisFrame = false;
					hasNativeScenePayload = false;
					lastNativeScenePayloadNanos = 0L;
					nativeSceneWarmupFramesRemaining = 0;
					nativeSceneTransitionGraceActive = false;
				appliedFramePacingMode = null;
				suppressedFrameErrors = 0;
				loggedFirstDraw = false;
				loggedFirstUiSample = false;
					loggedUiBlitDisabledNotice = false;
					loggedTerrainPreviewNotice = false;
					loggedNativeTerrainNotice = false;
					loggedNativeTerrainOffsetFallbackNotice = false;
					loggedNativeTerrainTopDownFallbackNotice = false;
					loggedNativeTerrainTextureNotice = false;
					loggedNativeTerrainUvTextureNotice = false;
					loggedNativeTerrainTextureAtlasFullNotice = false;
					loggedNativeTerrainTextureSamplingDisabledNotice = false;
					loggedNativeStaticObjectsNotice = false;
					loggedNativeStaticObjectCapNotice = false;
					loggedNativeHardwareRayTracingNotice = false;
					loggedUiOnlyFallbackNotice = false;
					loggedSoftwareSceneNotice = false;
					loggedProofOverlayNotice = false;
					loggedSolidColorTestNotice = false;
					loggedStartupEnvOverrides = false;
					callbackFlags = 0;
					menuWalkInteractionCount = 0L;
					nativeTerrainVertexCount = 0;
					nativeTerrainTextureSlotCache.clear();
					nativeTerrainTextureSliceCache.clear();
					nativeTerrainTextureAtlasPixels = new int[0];
					nativeTerrainTextureSliceCount = 0;
					emittedRoofTriangles = 0;
					skippedRoofTriangles = 0;
					roofFallbackDisabled = false;
					proofOverlayFrameCounter = 0L;
				log.info("Metal GPU backend stopped");
			});
	}

	@Override
	public void draw(int overlayColor)
	{
		if (!running)
		{
			return;
		}

		if (!loggedFirstDraw)
		{
			loggedFirstDraw = true;
			log.info("Metal GPU first draw callback fired (overlayColor=0x{})", Integer.toHexString(overlayColor));
		}
		updatePerformanceMetrics();
		tickNativeSceneWarmup();
		fullRebuildFallbackUsedThisFrame = false;
		nativeStaticObjectZoneCacheReusedThisFrame = 0;
		nativeStaticObjectZoneCacheRebuiltThisFrame = 0;
		sceneSwapDirtyRebuildRequested = false;
		long sourceBuildStartNanos = System.nanoTime();
		proofOverlayFrameCounter++;
		enforceConflictingPluginShutdown();
		reassertUnlockedFpsTarget();

		CanvasMetrics metrics = computeCanvasMetrics(client.getCanvas());
		int[] uiPixels = null;
		int uiWidth = 0;
		int uiHeight = 0;
		float[] sceneVertices = null;
		float[] sceneCameraParams = null;
		int sceneVertexCount = 0;
		int[] sceneTextureAtlasPixels = null;
		int sceneTextureSliceCount = 0;
		int sceneTextureAtlasVersion = 0;
		boolean softwareSceneBaselineEnabled = rendererTakeoverActive && isSoftwareSceneBaselineEnabled();
		boolean nativeTerrainGameStateEligible = isNativeTerrainGameStateEligible();
		boolean nativeSceneTransitionGraceActive = isNativeSceneTransitionGraceWindowActive();
		boolean terrainPreviewEnabled = rendererTakeoverActive
			&& config.terrainPreviewEnabled()
			&& nativeTerrainGameStateEligible
			&& !softwareSceneBaselineEnabled;
		boolean nativeTerrainSceneEnabled = rendererTakeoverActive
			&& config.nativeTerrainSceneEnabled()
			&& (nativeTerrainGameStateEligible || nativeSceneTransitionGraceActive)
			&& !softwareSceneBaselineEnabled;
		boolean useStagedUiUpload = false;
		boolean sceneTestTriangleEnabled = config.sceneTestTriangleEnabled();
		boolean proofOverlayEnabled = rendererTakeoverActive
			&& config.proofOverlayEnabled()
			&& !softwareSceneBaselineEnabled;
		boolean solidColorVisibilityTestEnabled = rendererTakeoverActive && isSolidColorVisibilityTestEnabled();
		boolean usingProjectedTerrainPreview = false;
		boolean forceClearOverlayColor = false;
		boolean nativeDepthTestEnabled = config.nativeDepthTestEnabled();
		boolean nativeAlphaPassEnabled = config.nativeAlphaPassEnabled();
		boolean nativeUiKeyBlackCompositeEnabled = config.nativeUiKeyBlackCompositeEnabled();
		boolean nativeHardwareRayTracingEnabled = config.nativeHardwareRayTracingEnabled();
			if (nativeHardwareRayTracingEnabled && !loggedNativeHardwareRayTracingNotice)
			{
				loggedNativeHardwareRayTracingNotice = true;
				log.info("Experimental native hardware ray tracing debug view requested (replaces raster scene shading)");
			}
		else if (!nativeHardwareRayTracingEnabled)
		{
			loggedNativeHardwareRayTracingNotice = false;
		}
		clearSourceSceneBuildSnapshot();

		if (solidColorVisibilityTestEnabled)
		{
			uiPixels = null;
			uiWidth = 0;
			uiHeight = 0;
			useStagedUiUpload = false;
			sceneTestTriangleEnabled = false;
			overlayColor = nextSolidColorTestColor(proofOverlayFrameCounter);
			forceClearOverlayColor = true;
			if (!loggedSolidColorTestNotice)
			{
				loggedSolidColorTestNotice = true;
				log.info("Solid color visibility test active: flashing clear-color output (no UI/scene upload)");
			}
		}
		else if (softwareSceneBaselineEnabled && buildSoftwareSceneFrame())
		{
			uiPixels = softwareScenePixels;
			uiWidth = softwareSceneWidth;
			uiHeight = softwareSceneHeight;
			useStagedUiUpload = config.useStagedUiUpload();
			sceneTestTriangleEnabled = false;
			logUiSampleOnce(uiPixels, uiWidth, uiHeight, overlayColor);
			if (!loggedSoftwareSceneNotice)
			{
				loggedSoftwareSceneNotice = true;
				log.info("Software scene baseline active: BufferProvider {}x{}", uiWidth, uiHeight);
			}
		}
		else if (proofOverlayEnabled && buildProofOverlayFrame(metrics))
		{
			uiPixels = proofOverlayPixels;
			uiWidth = proofOverlayWidth;
			uiHeight = proofOverlayHeight;
			useStagedUiUpload = config.useStagedUiUpload();
			sceneTestTriangleEnabled = false;
			logUiSampleOnce(uiPixels, uiWidth, uiHeight, overlayColor);
			if (!loggedProofOverlayNotice)
			{
				loggedProofOverlayNotice = true;
				log.info("Proof overlay test source active: {}x{}", uiWidth, uiHeight);
			}
		}
		else if (nativeTerrainSceneEnabled && nativeTerrainGameStateEligible && buildNativeTerrainSceneMesh())
		{
			sceneVertices = nativeTerrainVertices;
			sceneCameraParams = buildNativeSceneCameraParams(metrics);
			sceneVertexCount = nativeTerrainVertexCount;
			if (isNativeTextureSamplingEnabled())
			{
				sceneTextureAtlasPixels = nativeTerrainTextureAtlasPixels;
				sceneTextureSliceCount = nativeTerrainTextureSliceCount;
				sceneTextureAtlasVersion = nativeTerrainTextureAtlasVersion;
			}
			sceneTestTriangleEnabled = false;
			if (config.uiBlitEnabled() && buildSoftwareSceneFrame())
			{
				uiPixels = softwareScenePixels;
				uiWidth = softwareSceneWidth;
				uiHeight = softwareSceneHeight;
				useStagedUiUpload = config.useStagedUiUpload();
				logUiSampleOnce(uiPixels, uiWidth, uiHeight, overlayColor);
				logTerrainPreviewMessage(String.format(
					"Native terrain scene UI composition active: BufferProvider %dx%d",
					uiWidth, uiHeight));
			}
			else if (config.uiBlitEnabled())
			{
				logTerrainPreviewMessage("Native terrain scene UI composition unavailable this frame (no BufferProvider payload)");
			}
			if (!loggedNativeTerrainNotice)
			{
				loggedNativeTerrainNotice = true;
				log.info("Native terrain scene active: vertexCount={}", sceneVertexCount);
			}
		}
		else if (nativeTerrainSceneEnabled && nativeSceneTransitionGraceActive && hasNativeScenePayload && nativeTerrainVertexCount > 0)
		{
			sceneVertices = nativeTerrainVertices;
			sceneCameraParams = buildNativeSceneCameraParams(metrics);
			sceneVertexCount = nativeTerrainVertexCount;
			if (isNativeTextureSamplingEnabled())
			{
				sceneTextureAtlasPixels = nativeTerrainTextureAtlasPixels;
				sceneTextureSliceCount = nativeTerrainTextureSliceCount;
				sceneTextureAtlasVersion = nativeTerrainTextureAtlasVersion;
			}
			sceneTestTriangleEnabled = false;
			if (config.uiBlitEnabled() && buildSoftwareSceneFrame())
			{
				uiPixels = softwareScenePixels;
				uiWidth = softwareSceneWidth;
				uiHeight = softwareSceneHeight;
				useStagedUiUpload = config.useStagedUiUpload();
				logUiSampleOnce(uiPixels, uiWidth, uiHeight, overlayColor);
				logTerrainPreviewMessage(String.format(
					"Native terrain scene transition grace reused payload: BufferProvider %dx%d",
					uiWidth, uiHeight));
				if (!loggedNativeTerrainNotice)
				{
					loggedNativeTerrainNotice = true;
					log.info("Native terrain scene active: vertexCount={} (grace reused)", sceneVertexCount);
				}
			}
			else if (config.uiBlitEnabled())
			{
				logTerrainPreviewMessage("Native terrain transition grace active but UI composition payload unavailable");
			}
		}
		else if (terrainPreviewEnabled)
		{
			boolean builtTerrainPreview = false;
			if (buildProjectedTerrainPreview())
			{
				usingProjectedTerrainPreview = true;
				builtTerrainPreview = true;
			}
			else if (buildTerrainPreview())
			{
				builtTerrainPreview = true;
				logTerrainPreviewMessage("Projected terrain preview unavailable; falling back to heightmap preview");
			}

			if (builtTerrainPreview)
			{
				uiPixels = terrainPreviewPixels;
				uiWidth = terrainPreviewWidth;
				uiHeight = terrainPreviewHeight;
				useStagedUiUpload = config.useStagedUiUpload();
				sceneTestTriangleEnabled = false;
				logUiSampleOnce(uiPixels, uiWidth, uiHeight, overlayColor);
				if (!loggedTerrainPreviewNotice)
				{
					loggedTerrainPreviewNotice = true;
					if (usingProjectedTerrainPreview)
					{
						log.info("Projected terrain scene pass active: {}x{} (scale={}%)",
							uiWidth, uiHeight,
							clampInt(config.projectedTerrainResolutionPercent(),
								PROJECTED_TERRAIN_SCALE_MIN_PERCENT,
								PROJECTED_TERRAIN_SCALE_MAX_PERCENT));
					}
					else
					{
						log.info("Heightmap terrain scene pass active: {}x{}", uiWidth, uiHeight);
					}
				}
			}
			else
			{
				logTerrainPreviewMessage("Terrain preview unavailable this frame; using test triangle fallback");
				sceneTestTriangleEnabled = true;
			}
		}
		else if (rendererTakeoverActive && config.uiBlitEnabled() && buildSoftwareSceneFrame())
		{
			uiPixels = softwareScenePixels;
			uiWidth = softwareSceneWidth;
			uiHeight = softwareSceneHeight;
			useStagedUiUpload = config.useStagedUiUpload();
			sceneTestTriangleEnabled = false;
			logUiSampleOnce(uiPixels, uiWidth, uiHeight, overlayColor);
			if (!loggedUiOnlyFallbackNotice)
			{
				loggedUiOnlyFallbackNotice = true;
				log.info("UI-only fallback active (native scene unavailable for current state)");
			}
		}
		else if (config.uiBlitEnabled() && !loggedUiBlitDisabledNotice)
		{
			loggedUiBlitDisabledNotice = true;
			log.info("No active pixel source this frame; UI blit enabled but scene source was unavailable");
		}

		if (rendererTakeoverActive
			&& uiPixels == null
			&& sceneVertexCount == 0
			&& !sceneTestTriangleEnabled
			&& !forceClearOverlayColor)
		{
			sceneTestTriangleEnabled = true;
			logTerrainPreviewMessage("No scene source enabled with renderer takeover; forcing test triangle fallback");
		}
		updateSourceBuildMs((System.nanoTime() - sourceBuildStartNanos) / 1_000_000d);

		try
		{
			CanvasInsetOffsets insetOffsets = computeCanvasInsetOffsets(client.getCanvas());
			if (insetOffsets.offsetX != lastInsetOffsetX || insetOffsets.offsetY != lastInsetOffsetY)
			{
				lastInsetOffsetX = insetOffsets.offsetX;
				lastInsetOffsetY = insetOffsets.offsetY;
				log.info("Metal GPU inset offsets updated: x={} y={}", lastInsetOffsetX, lastInsetOffsetY);
				controller.onInsets(lastInsetOffsetX, lastInsetOffsetY);
			}

			if (metrics.widthPixels != lastWidth
				|| metrics.heightPixels != lastHeight
				|| Float.compare(metrics.scaleX, lastScaleX) != 0
				|| Float.compare(metrics.scaleY, lastScaleY) != 0)
			{
				int previousWidth = lastWidth;
				int previousHeight = lastHeight;
				float previousScaleX = lastScaleX;
				float previousScaleY = lastScaleY;
				lastWidth = metrics.widthPixels;
				lastHeight = metrics.heightPixels;
				lastScaleX = metrics.scaleX;
				lastScaleY = metrics.scaleY;
				log.info("Metal GPU resize metrics: {}x{} ({}x{}) -> {}x{} ({}x{})",
					previousWidth, previousHeight, previousScaleX, previousScaleY,
					metrics.widthPixels, metrics.heightPixels, metrics.scaleX, metrics.scaleY);
				controller.onResize(metrics.widthPixels, metrics.heightPixels, metrics.scaleX, metrics.scaleY);
			}

				applyFramePacingModeIfNeeded();

				long submitStartNanos = System.nanoTime();
				controller.onDrawFrame(overlayColor, uiPixels, uiWidth, uiHeight, useStagedUiUpload,
					sceneTestTriangleEnabled, forceClearOverlayColor,
				nativeDepthTestEnabled, nativeAlphaPassEnabled, nativeUiKeyBlackCompositeEnabled,
				nativeHardwareRayTracingEnabled,
				sceneCameraParams,
				sceneVertices, sceneVertexCount,
				sceneTextureAtlasPixels, sceneTextureSliceCount, sceneTextureAtlasVersion);
			updateSubmitMs((System.nanoTime() - submitStartNanos) / 1_000_000d);
			updateNativeMetrics();

				if ((proofOverlayFrameCounter % 120L) == 0L)
				{
					logSceneCallbackSummary();
					String callbackMode = rendererTakeoverActive ? (client.isGpu() ? "callback" : "software-baseline") : "off";
					log.info("Metal GPU draw heartbeat: frame={} running={} takeover={} overlay=0x{} "
						+ "drawFps={} drawMs={} presentFps={} presentMs={} "
						+ "build={} terrainBuild={} objectBuild={} entityBuild={} submit={} native={} scene={} uiUpload={} uiDraw={} "
						+ "sceneVtx={} terrainTri={} objectTri={} objectModels={} entityTri={} entityModels={} players={} npcs={} texSlices={} "
						+ "cull={}+{} depth={} alpha={} keyBlack={} rt={} callbackMode={} callbackFlags=0x{} walkMoves={}"
						+ " pacing={}",
						proofOverlayFrameCounter,
						running,
						rendererTakeoverActive,
						Integer.toHexString(overlayColor),
						formatPerfValue(perfMeasuredFps),
						formatPerfValue(perfSmoothedFrameMs),
						formatPerfValue(perfPresentMeasuredFps),
						formatPerfValue(perfPresentSmoothedFrameMs),
						formatPerfValue(perfSourceBuildMs),
						formatPerfValue(perfSourceTerrainBuildMs),
						formatPerfValue(perfSourceObjectBuildMs),
						formatPerfValue(perfSourceEntityBuildMs),
						formatPerfValue(perfSubmitMs),
						formatPerfValue(perfNativeFrameMs),
						formatPerfValue(perfNativeSceneMs),
						formatPerfValue(perfNativeUiUploadMs),
						formatPerfValue(perfNativeUiDrawMs),
						perfSceneVertexCount,
						perfSceneTerrainTriangleCount,
						perfSceneObjectTriangleCount,
						perfSceneObjectModelCount,
						perfSceneEntityTriangleCount,
						perfSceneEntityModelCount,
						perfScenePlayerEntityCount,
						perfSceneNpcEntityCount,
						perfSceneTextureSliceCount,
						getNativeSceneCullRadiusTiles(),
						getNativeObjectCullRadiusBonusTiles(),
						nativeDepthTestEnabled,
						nativeAlphaPassEnabled,
						nativeUiKeyBlackCompositeEnabled,
						nativeHardwareRayTracingEnabled,
						callbackMode,
						Integer.toHexString(callbackFlags),
						menuWalkInteractionCount,
						getFramePacingModeLabel());
				}
		}
		catch (RenderBackendException ex)
		{
			long now = System.nanoTime();

			if (now >= nextFrameErrorLogNanos)
			{
				log.error("Metal GPU frame failed ({} suppressed errors in last {}ms)",
					suppressedFrameErrors, TimeUnit.NANOSECONDS.toMillis(FRAME_ERROR_LOG_THROTTLE_NS),
					ex);
				nextFrameErrorLogNanos = now + FRAME_ERROR_LOG_THROTTLE_NS;
				suppressedFrameErrors = 0;
			}
			else
			{
				suppressedFrameErrors++;
			}
		}
	}

	@Override
	public void swapScene(Scene scene)
	{
		sceneGeneration++;
		sceneSwapDirtyRebuildRequested = true;
		dirtyZones.clear();
		dirtyZoneGeneration.clear();
		nativeStaticObjectZoneCache.clear();
		nativeStaticObjectZoneCacheVertexCount = 0;
		armNativeSceneWarmup("swapScene");

		logSceneGeneration();
	}

	@Override
	public void preSceneDraw(Scene scene, float cameraX, float cameraY, float cameraZ, float pitch, float yaw,
		int cameraPitch, int cameraYaw, int renderFlags, Set<Integer> visibleTiles)
	{
		preSceneDrawCallbackCount++;
		preSceneVisibleTilesAvailable = visibleTiles != null;
		preSceneVisibleTiles = visibleTiles != null ? new HashSet<>(visibleTiles) : Collections.emptySet();
	}

	@Override
	public void drawPass(Projection projection, Scene scene, int renderFlags)
	{
		drawPassCallbackCount++;
	}

	@Override
	public void drawZoneOpaque(Projection projection, Scene scene, int plane, int x)
	{
		drawZoneOpaqueCallbackCount++;
	}

	@Override
	public void drawZoneAlpha(Projection projection, Scene scene, int plane, int x, int y)
	{
		drawZoneAlphaCallbackCount++;
	}

	@Override
	public void drawDynamic(Projection projection, Scene scene, TileObject tile, Renderable renderable, Model model,
		int plane, int x, int y, int z)
	{
		drawDynamicCallbackCount++;
	}

	@Override
	public void drawDynamic(int renderFlags, Projection projection, Scene scene, TileObject tile, Renderable renderable,
		Model model, int plane, int x, int y, int z)
	{
		drawDynamicWithFlagCallbackCount++;
	}

	@Override
	public void drawTemp(Projection projection, Scene scene, GameObject gameObject, Model model, int x, int y, int z, int alpha)
	{
		drawTempCallbackCount++;
	}

	@Subscribe
	public void onMenuOptionClicked(MenuOptionClicked event)
	{
		if (event == null)
		{
			return;
		}

		MenuAction action = event.getMenuAction();
		String option = event.getMenuOption();
		if (action == MenuAction.WALK || "Walk here".equalsIgnoreCase(option))
		{
			menuWalkInteractionCount++;
		}
	}

	@Override
	public void invalidateZone(Scene scene, int plane, int x)
	{
		invalidateZoneCallbackCount++;
		long zoneKey = makeZoneKey(scene, plane, x);
		dirtyZones.add(zoneKey);
		dirtyZoneGeneration.put(zoneKey, sceneGeneration);
	}

	private void logSceneCallbackSummary()
	{
		if ((proofOverlayFrameCounter % CALLBACK_SUMMARY_LOG_INTERVAL_FRAMES) != 0L)
		{
			return;
		}

		log.info("Metal GPU scene callback summary: frame={} preSceneDraw={} drawPass={} drawZoneOpaque={} "
			+ "drawZoneAlpha={} drawDynamic={} drawDynamicWithFlags={} drawTemp={} invalidateZone={} walkMoves={}",
			proofOverlayFrameCounter,
			preSceneDrawCallbackCount,
			drawPassCallbackCount,
			drawZoneOpaqueCallbackCount,
			drawZoneAlphaCallbackCount,
			drawDynamicCallbackCount,
			drawDynamicWithFlagCallbackCount,
			drawTempCallbackCount,
			invalidateZoneCallbackCount,
			menuWalkInteractionCount);
		log.debug("Metal GPU scene delta state: sceneGeneration={} dirtyZoneCount={} sceneSwapRebuild={}"
			+ " fullRebuildFallbackThisFrame={}",
			sceneGeneration,
			dirtyZones.size(),
			sceneSwapDirtyRebuildRequested,
			fullRebuildFallbackUsedThisFrame);

		preSceneDrawCallbackCount = 0L;
		drawPassCallbackCount = 0L;
		drawZoneOpaqueCallbackCount = 0L;
		drawZoneAlphaCallbackCount = 0L;
		drawDynamicCallbackCount = 0L;
		drawDynamicWithFlagCallbackCount = 0L;
		drawTempCallbackCount = 0L;
		invalidateZoneCallbackCount = 0L;
		menuWalkInteractionCount = 0L;
	}

	private void logSceneGeneration()
	{
		if (!log.isDebugEnabled())
		{
			return;
		}

		long now = System.nanoTime();
		if (now < nextSceneStateLogNanos)
		{
			return;
		}

		log.debug("Metal GPU scene swap detected; sceneGeneration={} sceneSwapDirtyRebuildRequested={}",
			sceneGeneration,
			sceneSwapDirtyRebuildRequested);
		nextSceneStateLogNanos = now + SCENE_STATE_LOG_THROTTLE_NS;
	}

	private void armNativeSceneWarmup(String reason)
	{
		if (reason == null)
		{
			reason = "unknown";
		}

		nativeSceneWarmupFramesRemaining = getNativeSceneWarmupFrameLimit();
		if (nativeSceneWarmupFramesRemaining > 0 && log.isDebugEnabled())
		{
			nextNativeSceneWarmupLogNanos = 0L;
			log.debug("Native scene warmup armed (reason={}) for {} frames",
				reason,
				nativeSceneWarmupFramesRemaining);
		}
	}

	private void tickNativeSceneWarmup()
	{
		if (nativeSceneWarmupFramesRemaining <= 0)
		{
			return;
		}

		nativeSceneWarmupFramesRemaining--;
		if (!log.isDebugEnabled())
		{
			return;
		}

		long now = System.nanoTime();
		if (nativeSceneWarmupFramesRemaining == 0)
		{
			log.debug("Native scene warmup expired; static-object budget returns to configured value");
			nextNativeSceneWarmupLogNanos = now + SCENE_STATE_LOG_THROTTLE_NS;
			return;
		}

		if (now < nextNativeSceneWarmupLogNanos)
		{
			return;
		}

		int configuredBudget = getStaticObjectTriangleBudget();
		log.debug("Native scene warmup active: framesRemaining={} effectiveStaticObjectBudget={}",
			nativeSceneWarmupFramesRemaining,
			configuredBudget);
		nextNativeSceneWarmupLogNanos = now + SCENE_STATE_LOG_THROTTLE_NS;
	}

	private void logNativeStaticObjectZoneCacheUsage()
	{
		if (!log.isDebugEnabled())
		{
			return;
		}

		long now = System.nanoTime();
		if (now < nextNativeStaticObjectZoneCacheLogNanos)
		{
			return;
		}

		log.debug("Native static-object zone cache usage: reusedZones={} rebuiltZones={} fallbackFullRebuild={} cacheEntries={} dirtyZones={}",
			nativeStaticObjectZoneCacheReusedThisFrame,
			nativeStaticObjectZoneCacheRebuiltThisFrame,
			fullRebuildFallbackUsedThisFrame,
			nativeStaticObjectZoneCache.size(),
			dirtyZones.size());
		nextNativeStaticObjectZoneCacheLogNanos = now + SCENE_STATE_LOG_THROTTLE_NS;
	}

	private boolean isNativeSceneTransitionGraceWindowActive()
	{
		if (!config.nativeSceneTransitionGraceEnabled())
		{
			if (nativeSceneTransitionGraceActive)
			{
				nativeSceneTransitionGraceActive = false;
			}
			return false;
		}
		if (isLoginScreenState())
		{
			if (nativeSceneTransitionGraceActive)
			{
				nativeSceneTransitionGraceActive = false;
			}
			return false;
		}
		if (!isNativeSceneTransitionState())
		{
			if (nativeSceneTransitionGraceActive)
			{
				logTransitionGraceState(false, System.nanoTime(), 0L);
			}
			return false;
		}
		if (!hasNativeScenePayload)
		{
			return false;
		}

		long now = System.nanoTime();
		int graceMs = getNativeSceneTransitionGraceMs();
		if (graceMs <= 0)
		{
			return false;
		}

		long graceNanos = TimeUnit.MILLISECONDS.toNanos(graceMs);
		long payloadAgeNanos = now - lastNativeScenePayloadNanos;
		boolean active = payloadAgeNanos >= 0 && payloadAgeNanos <= graceNanos;
		logTransitionGraceState(active, now, graceNanos - payloadAgeNanos);
		return active;
	}

	private void logTransitionGraceState(boolean active, long now, long remainingGraceNanos)
	{
		if (!log.isDebugEnabled())
		{
			return;
		}

		if (active == nativeSceneTransitionGraceActive)
		{
			if (!active)
			{
				return;
			}

			if (now < nextSceneTransitionLogNanos)
			{
				return;
			}

			log.debug("Native scene transition grace active: payloadAgeMs={} remainingMs={} vertexCount={} warmupFramesRemaining={}",
				TimeUnit.NANOSECONDS.toMillis(now - lastNativeScenePayloadNanos),
				TimeUnit.NANOSECONDS.toMillis(Math.max(0L, remainingGraceNanos)),
				nativeTerrainVertexCount,
				nativeSceneWarmupFramesRemaining);
			nextSceneTransitionLogNanos = now + SCENE_STATE_LOG_THROTTLE_NS;
			return;
		}

		nativeSceneTransitionGraceActive = active;
		nextSceneTransitionLogNanos = now + SCENE_STATE_LOG_THROTTLE_NS;

		if (active)
		{
			log.debug("Native scene transition grace started: payloadAgeMs={} remainingMs={} vertexCount={}",
				TimeUnit.NANOSECONDS.toMillis(now - lastNativeScenePayloadNanos),
				TimeUnit.NANOSECONDS.toMillis(Math.max(0L, remainingGraceNanos)),
				nativeTerrainVertexCount);
		}
		else
		{
			log.debug("Native scene transition grace expired: payloadAgeMs={} payloadValid={}",
				TimeUnit.NANOSECONDS.toMillis(now - lastNativeScenePayloadNanos),
				hasNativeScenePayload);
		}
	}

	private boolean isNativeSceneTransitionState()
	{
		GameState gameState = client.getGameState();
		return gameState == GameState.LOADING || gameState == GameState.HOPPING || gameState == GameState.CONNECTION_LOST;
	}

	private boolean isLoginScreenState()
	{
		GameState gameState = client.getGameState();
		return gameState == GameState.LOGIN_SCREEN || gameState == GameState.LOGIN_SCREEN_AUTHENTICATOR;
	}

	private static long makeZoneKey(Scene scene, int plane, int packedZoneCoordinate)
	{
		int worldViewId = scene == null ? 0 : scene.getWorldViewId();
		int zoneX = packedZoneCoordinate & 0x7F;
		int zoneZ = (packedZoneCoordinate >>> 7) & 0x7F;
		return ((long) (worldViewId & 0xFFFFF) << 43)
			| ((long) (plane & 0x7) << 40)
			| ((long) (zoneX & 0x7FFFF) << 20)
			| (zoneZ & 0xFFFFF);
	}

	@Provides
	MetalGpuConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(MetalGpuConfig.class);
	}

	private static boolean isAppleSilicon()
	{
		String osName = System.getProperty("os.name", "").toLowerCase();
		String arch = System.getProperty("os.arch", "").toLowerCase();
		return osName.contains("mac") && (arch.equals("aarch64") || arch.equals("arm64"));
	}

	private static String resolveDevNativeLibPath()
	{
		String existing = System.getProperty("runelite.metal.native.path");
		if (existing != null && !existing.trim().isEmpty())
		{
			return null;
		}

		Path userDir;
		try
		{
			userDir = Paths.get(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
		}
		catch (RuntimeException ex)
		{
			return null;
		}

		Path[] candidates = new Path[]
		{
			userDir.resolve("native").resolve("src").resolve("librunelite_metal.dylib"),
			userDir.resolve("native").resolve("librunelite_metal.dylib"),
			userDir.resolve("build").resolve("native").resolve("librunelite_metal.dylib")
		};

		for (Path candidate : candidates)
		{
			if (Files.isRegularFile(candidate))
			{
				return candidate.toAbsolutePath().normalize().toString();
			}
		}

		return null;
	}

	private void scheduleStartupAttempt()
	{
		clientThread.invokeLater(() ->
		{
			if (!startupRequested || running)
			{
				return true;
			}

			Canvas canvas = client.getCanvas();
			if (!isCanvasReadyForStartup(canvas))
			{
				logStartupRetry("Deferring Metal backend startup until canvas is ready: {}",
					describeCanvas(canvas));
				return false;
			}

			CanvasMetrics metrics = computeCanvasMetrics(canvas);
			lastWidth = metrics.widthPixels;
			lastHeight = metrics.heightPixels;
			lastScaleX = metrics.scaleX;
			lastScaleY = metrics.scaleY;

				try
				{
					controller.start(canvas, metrics.widthPixels, metrics.heightPixels, metrics.scaleX, metrics.scaleY);
					CanvasInsetOffsets insetOffsets = computeCanvasInsetOffsets(canvas);
					lastInsetOffsetX = insetOffsets.offsetX;
					lastInsetOffsetY = insetOffsets.offsetY;
					controller.onInsets(lastInsetOffsetX, lastInsetOffsetY);
					log.info("Metal GPU startup inset offsets: x={} y={}", lastInsetOffsetX, lastInsetOffsetY);
					boolean solidTestOverride = isSolidColorTestOverrideEnabled();
					rendererTakeoverActive = config.rendererTakeoverEnabled() || solidTestOverride;
					if (solidTestOverride && !config.rendererTakeoverEnabled())
					{
						log.info("Renderer takeover forced by RUNELITE_METAL_SOLID_TEST override");
					}
					logStartupEnvironmentOverrides();
						if (rendererTakeoverActive)
						{
							takeoverCanvas = canvas;
							enforceConflictingPluginShutdown();
							MetalFramePacingMode startupPacingMode = config.framePacingMode();
							if (startupPacingMode == null)
							{
								startupPacingMode = MetalFramePacingMode.FOLLOW_DISPLAY;
							}
							controller.onPresentationMode(startupPacingMode == MetalFramePacingMode.FOLLOW_DISPLAY);
							appliedFramePacingMode = startupPacingMode;
							log.info("Presentation pacing initialized: {}", startupPacingMode);
							callbackFlags = isExperimentalGpuCallbackFlagsEnabled()
								? (DrawCallbacks.GPU | DrawCallbacks.ZBUF)
								: 0;
							log.info("Metal GPU callback flags mode: enabled={} callbackFlags=0x{}",
								callbackFlags != 0,
								Integer.toHexString(callbackFlags));
							if (isSoftwareSceneBaselineEnabled())
							{
							// Keep default RuneLite software scene rendering active.
							// We blit BufferProvider via onClientTick rather than DrawCallbacks takeover.
							takeoverCanvas.setIgnoreRepaint(false);
							client.setDrawCallbacks(null);
							client.setGpuFlags(0);
							client.setUnlockedFps(false);
							client.setUnlockedFpsTarget(0);
							client.resizeCanvas();
							log.info("Renderer takeover enabled in software-scene baseline mode (DrawCallbacks passthrough)");
						}
								else
								{
									// Keep RuneLite software traversal active for world interaction, and hook
									// frame presentation via DrawCallbacks.draw() without forcing GPU flags.
									takeoverCanvas.setIgnoreRepaint(false);
									client.setDrawCallbacks(this);
									client.setGpuFlags(callbackFlags);
									client.setUnlockedFps(false);
									client.setUnlockedFpsTarget(0);
									client.resizeCanvas();
									log.info("Renderer takeover enabled in native scene callback passthrough mode (software traversal + Metal present)");
							}
						}
						else
						{
							log.info("Renderer takeover disabled; leaving RuneLite default renderer active");
						}
						running = true;
						nextStartupRetryLogNanos = 0L;
						armNativeSceneWarmup("startup");
						log.info("Metal GPU startup metrics: {}x{} scale {}x{} in {}ms",
							metrics.widthPixels, metrics.heightPixels, metrics.scaleX, metrics.scaleY,
							TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startupStartNanos));
					if (isSoftwareSceneBaselineEnabled())
					{
						scheduleSoftwareSceneBaselinePump();
					}
					return true;
				}
				catch (RenderBackendException ex)
			{
				logStartupRetry("Metal backend startup attempt failed; retrying", ex);
				return false;
			}
			});
	}

	private void scheduleSoftwareSceneBaselinePump()
	{
		clientThread.invokeLater(() ->
		{
			if (!startupRequested || !running || !rendererTakeoverActive)
			{
				return true;
			}

			// Keep pumping frames while default RuneLite rendering updates BufferProvider
			// on the same client thread.
			draw(0);
			return false;
		});
	}

	private void logStartupRetry(String message, Object... args)
	{
		if (!shouldLogStartupRetry())
		{
			return;
		}

		log.info(message, args);
	}

	private void logStartupRetry(String message, Throwable throwable)
	{
		if (!shouldLogStartupRetry())
		{
			return;
		}

		log.warn(message, throwable);
	}

	private boolean shouldLogStartupRetry()
	{
		long now = System.nanoTime();
		if (now < nextStartupRetryLogNanos)
		{
			return false;
		}

		nextStartupRetryLogNanos = now + STARTUP_RETRY_LOG_THROTTLE_NS;
		return true;
	}

	private static boolean isCanvasReadyForStartup(Canvas canvas)
	{
		return canvas != null
			&& canvas.isDisplayable()
			&& canvas.isShowing()
			&& canvas.getWidth() > 0
			&& canvas.getHeight() > 0;
	}

	private void enforceConflictingPluginShutdown()
	{
		if (!rendererTakeoverActive)
		{
			return;
		}

		long now = System.nanoTime();
		if (now < nextConflictEnforceNanos)
		{
			return;
		}
		nextConflictEnforceNanos = now + CONFLICT_ENFORCE_THROTTLE_NS;

		SwingUtilities.invokeLater(() ->
		{
			for (Plugin plugin : pluginManager.getPlugins())
			{
				if (plugin == this)
				{
					continue;
				}

					String className = plugin.getClass().getName();
					boolean isConflict =
						"net.runelite.client.plugins.gpu.GpuPlugin".equals(className)
							|| "rs117.hd.HdPlugin".equals(className)
							|| "net.runelite.client.plugins.fps.FpsPlugin".equals(className);
					if (!isConflict)
					{
						continue;
					}

				boolean wasEnabled = pluginManager.isPluginEnabled(plugin);
				boolean wasActive = pluginManager.isPluginActive(plugin);
				if (!wasEnabled && !wasActive)
				{
					continue;
				}

				try
				{
					if (wasEnabled)
					{
						pluginManager.setPluginEnabled(plugin, false);
					}
					if (wasActive)
					{
						pluginManager.stopPlugin(plugin);
					}
					log.warn("Disabled conflicting plugin while Metal takeover is active: {} (enabled={} active={})",
						className, wasEnabled, wasActive);
				}
				catch (PluginInstantiationException ex)
				{
					log.warn("Failed to stop conflicting plugin {}", className, ex);
				}
			}
		});
	}

	private void reassertUnlockedFpsTarget()
	{
		if (!rendererTakeoverActive || client.getDrawCallbacks() != this)
		{
			return;
		}

		client.setUnlockedFps(true);
		client.setUnlockedFpsTarget(TAKEOVER_FPS_TARGET_MAX);
	}

	private void applyFramePacingModeIfNeeded() throws RenderBackendException
	{
		if (!rendererTakeoverActive)
		{
			return;
		}

		MetalFramePacingMode desiredMode = config.framePacingMode();
		if (desiredMode == null)
		{
			desiredMode = MetalFramePacingMode.FOLLOW_DISPLAY;
		}
		if (desiredMode == appliedFramePacingMode)
		{
			return;
		}

		controller.onPresentationMode(desiredMode == MetalFramePacingMode.FOLLOW_DISPLAY);
		appliedFramePacingMode = desiredMode;
		log.info("Presentation pacing mode updated: {}", desiredMode);
	}

	private static double smoothMsValue(double current, double sampleMs)
	{
		if (!Double.isFinite(sampleMs) || sampleMs <= 0d)
		{
			return current;
		}

		if (current <= 0d || !Double.isFinite(current))
		{
			return sampleMs;
		}

		return (current * 0.90d) + (sampleMs * 0.10d);
	}

	private void updateSourceBuildMs(double sourceBuildMs)
	{
		perfSourceBuildMs = smoothMsValue(perfSourceBuildMs, sourceBuildMs);
	}

	private void clearSourceSceneBuildSnapshot()
	{
		perfSourceTerrainBuildMs = 0d;
		perfSourceObjectBuildMs = 0d;
		perfSourceEntityBuildMs = 0d;
		perfSceneVertexCount = 0;
		perfSceneTerrainTriangleCount = 0;
		perfSceneObjectTriangleCount = 0;
		perfSceneObjectModelCount = 0;
		perfSceneEntityTriangleCount = 0;
		perfSceneEntityModelCount = 0;
		perfScenePlayerEntityCount = 0;
		perfSceneNpcEntityCount = 0;
		perfSceneTextureSliceCount = 0;
	}

	private void updateSourceSceneBuildMetrics(double terrainBuildMs, double objectBuildMs, double entityBuildMs,
		int vertexCount, int terrainTriangles, int objectTriangles, int objectModels,
		int entityTriangles, int entityModels, int playerEntities, int npcEntities,
		int textureSlices)
	{
		perfSourceTerrainBuildMs = Math.max(0d, terrainBuildMs);
		perfSourceObjectBuildMs = Math.max(0d, objectBuildMs);
		perfSourceEntityBuildMs = Math.max(0d, entityBuildMs);
		perfSceneVertexCount = Math.max(0, vertexCount);
		perfSceneTerrainTriangleCount = Math.max(0, terrainTriangles);
		perfSceneObjectTriangleCount = Math.max(0, objectTriangles);
		perfSceneObjectModelCount = Math.max(0, objectModels);
		perfSceneEntityTriangleCount = Math.max(0, entityTriangles);
		perfSceneEntityModelCount = Math.max(0, entityModels);
		perfScenePlayerEntityCount = Math.max(0, playerEntities);
		perfSceneNpcEntityCount = Math.max(0, npcEntities);
		perfSceneTextureSliceCount = Math.max(0, textureSlices);
	}

	private void updateSubmitMs(double submitMs)
	{
		perfSubmitMs = smoothMsValue(perfSubmitMs, submitMs);
	}

	private void updateNativeMetrics()
	{
		if (!rendererTakeoverActive)
		{
			return;
		}

		long now = System.nanoTime();
		if (now < nextPresentMetricPollNanos)
		{
			return;
		}

		nextPresentMetricPollNanos = now + PRESENT_METRIC_POLL_NS;
		perfPresentMeasuredFps = controller.getPresentFps();
		perfPresentSmoothedFrameMs = controller.getPresentFrameMs();
		perfNativeFrameMs = controller.getNativeFrameMs();
		perfNativeSceneMs = controller.getNativeSceneMs();
		perfNativeUiUploadMs = controller.getNativeUiUploadMs();
		perfNativeUiDrawMs = controller.getNativeUiDrawMs();
	}

	private static String describeCanvas(Canvas canvas)
	{
		if (canvas == null)
		{
			return "canvas=null";
		}

		return "displayable=" + canvas.isDisplayable()
			+ " showing=" + canvas.isShowing()
			+ " width=" + canvas.getWidth()
			+ " height=" + canvas.getHeight();
	}

	private boolean buildSoftwareSceneFrame()
	{
		BufferProvider bufferProvider = client.getBufferProvider();
		if (bufferProvider == null)
		{
			return false;
		}

		int[] pixels = bufferProvider.getPixels();
		int width = bufferProvider.getWidth();
		int height = bufferProvider.getHeight();
		if (pixels == null || width < 1 || height < 1)
		{
			return false;
		}

		long requiredPixels = (long) width * (long) height;
		if (requiredPixels <= 0L || requiredPixels > Integer.MAX_VALUE || pixels.length < requiredPixels)
		{
			logTerrainPreviewMessage(String.format(
				"Software scene buffer invalid: width=%d height=%d pixels.length=%d",
				width, height, pixels.length));
			return false;
		}

		softwareScenePixels = pixels;
		softwareSceneWidth = width;
		softwareSceneHeight = height;
		return true;
	}

	private boolean buildNativeTerrainSceneMesh()
	{
		Scene scene = client.getScene();
		if (scene == null)
		{
			logTerrainPreviewMessage("Native terrain mesh skipped: scene is null");
			return false;
		}

		int[][][] tileHeights = scene.getTileHeights();
		int plane = client.getPlane();
		if (tileHeights == null || plane < 0 || plane >= tileHeights.length)
		{
			logTerrainPreviewMessage(String.format(
				"Native terrain mesh skipped: invalid tile heights/plane (tileHeights=%s plane=%d levels=%d)",
				tileHeights == null ? "null" : "present",
				plane,
				tileHeights == null ? 0 : tileHeights.length));
			return false;
		}

		int[][] planeHeights = tileHeights[plane];
		if (planeHeights == null || planeHeights.length < 3 || planeHeights[0] == null || planeHeights[0].length < 3)
		{
			logTerrainPreviewMessage(String.format(
				"Native terrain mesh skipped: invalid plane heights (rows=%d firstRowCols=%d)",
				planeHeights == null ? 0 : planeHeights.length,
				(planeHeights == null || planeHeights.length == 0 || planeHeights[0] == null) ? 0 : planeHeights[0].length));
			return false;
		}
		Tile[][][] sceneTiles = scene.getTiles();
		TextureProvider textureProvider = client.getTextureProvider();

		int sceneWidth = Math.min(Perspective.SCENE_SIZE, planeHeights.length - 1);
		int sceneHeight = Math.min(Perspective.SCENE_SIZE, planeHeights[0].length - 1);
		if (sceneWidth < 2 || sceneHeight < 2)
		{
			logTerrainPreviewMessage(String.format(
				"Native terrain mesh skipped: scene dimensions too small (%dx%d)",
				sceneWidth, sceneHeight));
			return false;
		}

		int heightOffsetX = computeCenteredOffset(planeHeights.length, sceneWidth + 1);
		int heightOffsetY = computeCenteredOffset(planeHeights[0].length, sceneHeight + 1);
		int tileOffsetX = computeSceneTileOffsetX(sceneTiles, plane, sceneWidth);
		int tileOffsetY = computeSceneTileOffsetY(sceneTiles, plane, sceneHeight);
		if (heightOffsetX != 0 || heightOffsetY != 0 || tileOffsetX != 0 || tileOffsetY != 0)
		{
			tileHeights = buildCenteredSceneHeightView(tileHeights, sceneWidth, sceneHeight, heightOffsetX, heightOffsetY);
			sceneTiles = buildCenteredSceneTileView(sceneTiles, sceneWidth, sceneHeight, tileOffsetX, tileOffsetY);
			planeHeights = tileHeights[plane];
			logTerrainPreviewMessage(String.format(
				"Native scene centered view offsets applied: heights=(%d,%d) tiles=(%d,%d) worldViewId=%d",
				heightOffsetX, heightOffsetY, tileOffsetX, tileOffsetY, scene.getWorldViewId()));
		}

		int viewportWidth = client.getViewportWidth();
		int viewportHeight = client.getViewportHeight();
		int viewportXOffset = client.getViewportXOffset();
		int viewportYOffset = client.getViewportYOffset();
		if (viewportWidth < 1 || viewportHeight < 1)
		{
			CanvasMetrics canvasMetrics = computeCanvasMetrics(client.getCanvas());
			viewportWidth = canvasMetrics.widthPixels;
			viewportHeight = canvasMetrics.heightPixels;
			viewportXOffset = 0;
			viewportYOffset = 0;
			logTerrainPreviewMessage(String.format(
				"Native terrain mesh viewport fallback to canvas dimensions (%dx%d)",
				viewportWidth, viewportHeight));
		}
		if (viewportWidth < 1 || viewportHeight < 1)
		{
			logTerrainPreviewMessage("Native terrain mesh skipped: no valid viewport/canvas dimensions");
			return false;
		}

		int minHeight = Integer.MAX_VALUE;
		int maxHeight = Integer.MIN_VALUE;
		for (int y = 0; y <= sceneHeight; y++)
		{
			for (int x = 0; x <= sceneWidth; x++)
			{
				int height = planeHeights[x][y];
				if (height < minHeight)
				{
					minHeight = height;
				}
				if (height > maxHeight)
				{
					maxHeight = height;
				}
			}
		}
		if (minHeight == Integer.MAX_VALUE || maxHeight == Integer.MIN_VALUE)
		{
			logTerrainPreviewMessage("Native terrain mesh skipped: failed to compute terrain height range");
			return false;
		}

		int gridWidth = sceneWidth + 1;
		int gridHeight = sceneHeight + 1;
		int gridPointCount = gridWidth * gridHeight;
		ensureNativeTerrainProjectionCapacity(gridPointCount);
		ensureNativeTerrainColorCapacity(gridPointCount);
		int heightRange = Math.max(1, maxHeight - minHeight);
		populateNativeTerrainColors(planeHeights, sceneWidth, sceneHeight, minHeight, heightRange, gridWidth);
		DepthCameraState depthCamera = captureDepthCameraState();
		Player localPlayer = client.getLocalPlayer();
		LocalPoint focusLocalPoint = localPlayer != null ? localPlayer.getLocalLocation() : null;
		int focusSceneX;
		int focusSceneY;
		if (focusLocalPoint != null)
		{
			focusSceneX = clampInt(focusLocalPoint.getSceneX(), 0, sceneWidth);
			focusSceneY = clampInt(focusLocalPoint.getSceneY(), 0, sceneHeight);
		}
		else
		{
			// Fallback when player location is unavailable (startup/login transitions).
			focusSceneX = clampInt((int) (depthCamera.cameraX / Perspective.LOCAL_TILE_SIZE), 0, sceneWidth);
			focusSceneY = clampInt((int) (depthCamera.cameraY / Perspective.LOCAL_TILE_SIZE), 0, sceneHeight);
		}
		int baseCullRadius = Math.min(getNativeSceneCullRadiusTiles(), Math.max(sceneWidth, sceneHeight));
		int pitchCullBoost = computeNativeScenePitchCullBoost();
		int viewportCullBoost = computeNativeSceneViewportCullBoost(viewportWidth, viewportHeight);
		int objectCullRadius = Math.min(baseCullRadius + pitchCullBoost + viewportCullBoost + getNativeObjectCullRadiusBonusTiles(),
			Math.max(sceneWidth, sceneHeight));
		// Keep terrain coverage conservative to avoid cull-edge holes while object culling remains adaptive.
		int terrainCullRadius = Math.max(sceneWidth, sceneHeight);
		int terrainCullRadiusPlusOne = terrainCullRadius + 1;
		boolean renderTerrainTiles = isNativeTerrainTilesEnabled();
		boolean renderStaticObjects = config.nativeObjectsEnabled();
		logTerrainPreviewMessage(String.format(
			"Native scene cull focus=(%d,%d) terrainRadius=%d objectRadius=%d (base=%d pitchBoost=%d viewportBoost=%d) scene=%dx%d terrainTiles=%s staticObjects=%s",
			focusSceneX, focusSceneY, terrainCullRadius, objectCullRadius,
			baseCullRadius, pitchCullBoost, viewportCullBoost, sceneWidth, sceneHeight,
			Boolean.toString(renderTerrainTiles), Boolean.toString(renderStaticObjects)));

		int projectedVisibleCount = 0;
		for (int y = 0; y <= sceneHeight; y++)
		{
			for (int x = 0; x <= sceneWidth; x++)
			{
				int index = (y * gridWidth) + x;
				nativeTerrainProjectedValid[index] = false;
				if (Math.abs(x - focusSceneX) > terrainCullRadiusPlusOne || Math.abs(y - focusSceneY) > terrainCullRadiusPlusOne)
				{
					continue;
				}

				int localX = x * Perspective.LOCAL_TILE_SIZE;
				int localY = y * Perspective.LOCAL_TILE_SIZE;
				int worldHeight = planeHeights[x][y];

				nativeTerrainProjectedX[index] = localX;
				nativeTerrainProjectedY[index] = localY;
				nativeTerrainProjectedDepth[index] = worldHeight;
				nativeTerrainProjectedValid[index] = true;
				projectedVisibleCount++;
			}
		}

		if (renderTerrainTiles && projectedVisibleCount < 3)
		{
			logTerrainPreviewMessage(String.format(
				"Native terrain projection had too few visible points (%d) viewport=%dx%d offset=%d,%d",
				projectedVisibleCount, viewportWidth, viewportHeight, viewportXOffset, viewportYOffset));
			if (isNativeTopDownFallbackEnabled())
			{
				return buildNativeTerrainTopDownMesh(sceneWidth, sceneHeight, gridWidth, planeHeights, sceneTiles, plane,
					textureProvider, focusSceneX, focusSceneY, terrainCullRadius,
					"projection-visible-points");
			}
			logTerrainPreviewMessage("Top-down fallback disabled; continuing with object-only projected build");
			renderTerrainTiles = false;
		}

		int maxVertexCount = sceneWidth * sceneHeight * 6;
		ensureNativeTerrainVertexCapacity(maxVertexCount * NATIVE_TERRAIN_VERTEX_FLOATS);
		int cursor = 0;
		int emittedTriangleCount = 0;
		int texturedTileCount = 0;
		nativeSceneDynamicVertexStart = -1;
		nativeSceneDynamicNoDepthVertexStart = -1;
		long terrainBuildStartNanos = System.nanoTime();

		if (renderTerrainTiles)
		{
			for (int y = 0; y < sceneHeight; y++)
			{
				for (int x = 0; x < sceneWidth; x++)
				{
					if (Math.abs(x - focusSceneX) > terrainCullRadius || Math.abs(y - focusSceneY) > terrainCullRadius)
					{
						continue;
					}

					Tile tile = getSceneTile(sceneTiles, plane, x, y);
					if (tile == null)
					{
						continue;
					}

					TerrainModelBuildStats tileStats = appendProjectedSceneTileContent(
						tile, x, y,
						tileHeights, plane, gridWidth,
						viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
						depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
						depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
						textureProvider, cursor);
					cursor = tileStats.cursor;
					emittedTriangleCount += tileStats.triangleCount;
					texturedTileCount += tileStats.texturedTriangleCount;

					Tile bridge = tile.getBridge();
					if (bridge != null)
					{
						TerrainModelBuildStats bridgeStats = appendProjectedSceneTileContent(
							bridge, x, y,
							tileHeights, plane, gridWidth,
							viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
							depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
							depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
							textureProvider, cursor);
						cursor = bridgeStats.cursor;
						emittedTriangleCount += bridgeStats.triangleCount;
						texturedTileCount += bridgeStats.texturedTriangleCount;
					}
				}
			}
		}
		double terrainBuildMs = (System.nanoTime() - terrainBuildStartNanos) / 1_000_000d;

		int staticObjectTriangleCount = 0;
		int staticObjectModelCount = 0;
		int staticObjectTexturedTriangleCount = 0;
		double objectBuildMs = 0d;
		emittedRoofTriangles = 0;
		skippedRoofTriangles = 0;
		roofFallbackDisabled = false;
		if (renderStaticObjects)
		{
			long objectBuildStartNanos = System.nanoTime();
			int staticObjectTriangleBudget = getStaticObjectTriangleBudget();
			StaticObjectBuildStats objectStats = appendNativeStaticObjectMeshes(
				scene,
				sceneTiles, plane, sceneWidth, sceneHeight, textureProvider,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				focusSceneX, focusSceneY, objectCullRadius,
				depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
				depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
				cursor, staticObjectTriangleBudget);
			cursor = objectStats.cursor;
			staticObjectTriangleCount += objectStats.triangleCount;
			staticObjectModelCount += objectStats.modelCount;
			staticObjectTexturedTriangleCount += objectStats.texturedTriangleCount;

			if (isNativeRoofObjectsEnabled() && sceneTiles != null && (plane + 1) < sceneTiles.length
				&& staticObjectTriangleCount < staticObjectTriangleBudget)
			{
				int remainingBudget = staticObjectTriangleBudget - staticObjectTriangleCount;
				StaticObjectBuildStats roofStats = buildRoofStaticObjectMeshes(
					scene,
					sceneTiles, plane + 1, sceneWidth, sceneHeight, textureProvider,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					focusSceneX, focusSceneY, objectCullRadius,
					depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
					depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
					cursor, remainingBudget);
				cursor = roofStats.cursor;
				staticObjectTriangleCount += roofStats.triangleCount;
				staticObjectModelCount += roofStats.modelCount;
				staticObjectTexturedTriangleCount += roofStats.texturedTriangleCount;
			}

			logRoofVisibilityState();

			logNativeStaticObjectZoneCacheUsage();
			objectBuildMs = (System.nanoTime() - objectBuildStartNanos) / 1_000_000d;
		}

			int dynamicEntityTriangleCount = 0;
			int dynamicEntityModelCount = 0;
			int dynamicEntityTexturedTriangleCount = 0;
			int dynamicPlayerEntityCount = 0;
			int dynamicNpcEntityCount = 0;
			double entityBuildMs = 0d;
			int dynamicEntityVertexStart = cursor / NATIVE_TERRAIN_VERTEX_FLOATS;
			nativeSceneDynamicNoDepthVertexStart = -1;
			if (config.nativeDynamicEntitiesEnabled())
			{
				long entityBuildStartNanos = System.nanoTime();
				int dynamicEntityTriangleBudget = getDynamicEntityTriangleBudget();

				DynamicEntityBuildStats depthTestedStats = appendNativeDynamicEntityMeshes(
					plane, textureProvider,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					focusSceneX, focusSceneY, objectCullRadius,
					depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
					depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
					cursor, dynamicEntityTriangleBudget, false);
				cursor = depthTestedStats.cursor;
				dynamicEntityTriangleCount += depthTestedStats.triangleCount;
				dynamicEntityModelCount += depthTestedStats.modelCount;
				dynamicEntityTexturedTriangleCount += depthTestedStats.texturedTriangleCount;
				dynamicPlayerEntityCount += depthTestedStats.playerEntityCount;
				dynamicNpcEntityCount += depthTestedStats.npcEntityCount;

				int remainingTriangleBudget = Math.max(0, dynamicEntityTriangleBudget - depthTestedStats.triangleCount);
				if (remainingTriangleBudget > 0)
				{
					int noDepthVertexStart = cursor / NATIVE_TERRAIN_VERTEX_FLOATS;
					DynamicEntityBuildStats noDepthStats = appendNativeDynamicEntityMeshes(
						plane, textureProvider,
						viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
						focusSceneX, focusSceneY, objectCullRadius,
						depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
						depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
						cursor, remainingTriangleBudget, true);
					cursor = noDepthStats.cursor;
					dynamicEntityTriangleCount += noDepthStats.triangleCount;
					dynamicEntityModelCount += noDepthStats.modelCount;
					dynamicEntityTexturedTriangleCount += noDepthStats.texturedTriangleCount;
					dynamicPlayerEntityCount += noDepthStats.playerEntityCount;
					dynamicNpcEntityCount += noDepthStats.npcEntityCount;
					if (noDepthStats.triangleCount > 0)
					{
						nativeSceneDynamicNoDepthVertexStart = noDepthVertexStart;
					}
				}

				entityBuildMs = (System.nanoTime() - entityBuildStartNanos) / 1_000_000d;
			}
			nativeSceneDynamicVertexStart = dynamicEntityTriangleCount > 0 ? dynamicEntityVertexStart : -1;

			if ((emittedTriangleCount + staticObjectTriangleCount + dynamicEntityTriangleCount) <= 0 || cursor <= 0)
			{
				logTerrainPreviewMessage(String.format(
					"Native scene mesh had no visible triangles (terrain=%d objects=%d entities=%d scene=%dx%d viewport=%dx%d offset=%d,%d)",
					emittedTriangleCount, staticObjectTriangleCount, dynamicEntityTriangleCount,
					sceneWidth, sceneHeight, viewportWidth, viewportHeight, viewportXOffset, viewportYOffset));
				if (renderTerrainTiles && isNativeTopDownFallbackEnabled())
				{
					return buildNativeTerrainTopDownMesh(sceneWidth, sceneHeight, gridWidth, planeHeights, sceneTiles, plane,
						textureProvider, focusSceneX, focusSceneY, terrainCullRadius,
						"projection-triangle-build");
				}

				updateSourceSceneBuildMetrics(terrainBuildMs, objectBuildMs, entityBuildMs, 0,
					emittedTriangleCount, staticObjectTriangleCount, staticObjectModelCount,
					dynamicEntityTriangleCount, dynamicEntityModelCount, dynamicPlayerEntityCount, dynamicNpcEntityCount,
					nativeTerrainTextureSliceCount);
				return false;
			}

			nativeTerrainVertexCount = cursor / NATIVE_TERRAIN_VERTEX_FLOATS;
			updateSourceSceneBuildMetrics(terrainBuildMs, objectBuildMs, entityBuildMs, nativeTerrainVertexCount,
				emittedTriangleCount, staticObjectTriangleCount, staticObjectModelCount,
				dynamicEntityTriangleCount, dynamicEntityModelCount, dynamicPlayerEntityCount, dynamicNpcEntityCount,
				nativeTerrainTextureSliceCount);
			lastNativeScenePayloadNanos = System.nanoTime();
			hasNativeScenePayload = true;
			logTerrainPreviewMessage(String.format(
				"Native scene mesh built via projection: vertices=%d terrainTriangles=%d objectTriangles=%d objectTexturedTriangles=%d objectModels=%d entityTriangles=%d entityTexturedTriangles=%d entityModels=%d players=%d npcs=%d scene=%dx%d texturedTiles=%d atlasSlices=%d terrainMs=%.2f objectMs=%.2f entityMs=%.2f",
				nativeTerrainVertexCount, emittedTriangleCount, staticObjectTriangleCount, staticObjectTexturedTriangleCount, staticObjectModelCount,
				dynamicEntityTriangleCount, dynamicEntityTexturedTriangleCount, dynamicEntityModelCount, dynamicPlayerEntityCount, dynamicNpcEntityCount,
				sceneWidth, sceneHeight, texturedTileCount, nativeTerrainTextureSliceCount,
				terrainBuildMs, objectBuildMs, entityBuildMs));
			if (staticObjectTriangleCount > 0 && !loggedNativeStaticObjectsNotice)
			{
				loggedNativeStaticObjectsNotice = true;
				log.info("Native static objects active: triangles={} texturedTriangles={} models={} budget={}",
					staticObjectTriangleCount, staticObjectTexturedTriangleCount, staticObjectModelCount, getStaticObjectTriangleBudget());
			}
			if (dynamicEntityTriangleCount > 0 && !loggedNativeDynamicEntitiesNotice)
			{
				loggedNativeDynamicEntitiesNotice = true;
				log.info("Native dynamic entities active: triangles={} texturedTriangles={} models={} players={} npcs={} budget={}",
					dynamicEntityTriangleCount, dynamicEntityTexturedTriangleCount, dynamicEntityModelCount,
					dynamicPlayerEntityCount, dynamicNpcEntityCount, getDynamicEntityTriangleBudget());
			}
			return nativeTerrainVertexCount > 0;
		}

	private int appendNativeTerrainTriangle(int cursor, int i0, int i1, int i2,
		float u0, float v0,
		float u1, float v1,
		float u2, float v2,
		float textureSlot,
		float textureTintR, float textureTintG, float textureTintB)
	{
		cursor = appendNativeTerrainTriangleWithVertexColors(cursor,
			i0, i1, i2,
			u0, v0,
			u1, v1,
			u2, v2,
			textureSlot,
			textureTintR, textureTintG, textureTintB,
			nativeTerrainColorR[i0], nativeTerrainColorG[i0], nativeTerrainColorB[i0],
			nativeTerrainColorR[i1], nativeTerrainColorG[i1], nativeTerrainColorB[i1],
			nativeTerrainColorR[i2], nativeTerrainColorG[i2], nativeTerrainColorB[i2]);
		return cursor;
	}

	private int appendNativeTerrainTriangleWithVertexColors(int cursor,
		int i0, int i1, int i2,
		float u0, float v0,
		float u1, float v1,
		float u2, float v2,
		float textureSlot,
		float textureTintR, float textureTintG, float textureTintB,
		float r0, float g0, float b0,
		float r1, float g1, float b1,
		float r2, float g2, float b2)
	{
		cursor = appendNativeTerrainVertex(cursor,
			nativeTerrainProjectedX[i0], nativeTerrainProjectedY[i0], nativeTerrainProjectedDepth[i0],
			u0, v0, textureSlot,
			applyTextureAwareTint(r0, textureTintR),
			applyTextureAwareTint(g0, textureTintG),
			applyTextureAwareTint(b0, textureTintB),
			1f);
		cursor = appendNativeTerrainVertex(cursor,
			nativeTerrainProjectedX[i1], nativeTerrainProjectedY[i1], nativeTerrainProjectedDepth[i1],
			u1, v1, textureSlot,
			applyTextureAwareTint(r1, textureTintR),
			applyTextureAwareTint(g1, textureTintG),
			applyTextureAwareTint(b1, textureTintB),
			1f);
		cursor = appendNativeTerrainVertex(cursor,
			nativeTerrainProjectedX[i2], nativeTerrainProjectedY[i2], nativeTerrainProjectedDepth[i2],
			u2, v2, textureSlot,
			applyTextureAwareTint(r2, textureTintR),
			applyTextureAwareTint(g2, textureTintG),
			applyTextureAwareTint(b2, textureTintB),
			1f);
		return cursor;
	}

	private TerrainModelBuildStats appendProjectedSceneTileContent(
		Tile tile, int tileSceneX, int tileSceneY,
		int[][][] tileHeights, int fallbackPlane, int gridWidth,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int cursor)
	{
		TerrainModelBuildStats stats = new TerrainModelBuildStats(cursor);
		if (tile == null || tileHeights == null)
		{
			return stats;
		}

		TerrainModelBuildStats paintStats = appendProjectedSceneTilePaintTriangles(
			tile, tileSceneX, tileSceneY,
			tileHeights, fallbackPlane, gridWidth,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
			textureProvider, stats.cursor);
		stats.cursor = paintStats.cursor;
		stats.triangleCount += paintStats.triangleCount;
		stats.texturedTriangleCount += paintStats.texturedTriangleCount;

		SceneTileModel tileModel = tile.getSceneTileModel();
		if (tileModel != null)
		{
			int[][] renderHeights = resolveTileRenderHeights(tileHeights, tile, fallbackPlane);
			if (renderHeights != null)
			{
				TerrainModelBuildStats modelStats = appendProjectedSceneTileModelTriangles(
					tileModel, tileSceneX, tileSceneY,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
					textureProvider, renderHeights, stats.cursor);
				stats.cursor = modelStats.cursor;
				stats.triangleCount += modelStats.triangleCount;
				stats.texturedTriangleCount += modelStats.texturedTriangleCount;
			}
		}

		return stats;
	}

	private TerrainModelBuildStats appendProjectedSceneTilePaintTriangles(
		Tile tile, int tileSceneX, int tileSceneY,
		int[][][] tileHeights, int fallbackPlane, int gridWidth,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int cursor)
	{
		TerrainModelBuildStats stats = new TerrainModelBuildStats(cursor);
		if (tile == null || viewportWidth < 1 || viewportHeight < 1)
		{
			return stats;
		}

		SceneTilePaint paint = tile.getSceneTilePaint();
		if (paint == null || paint.getNeColor() == 12345678)
		{
			return stats;
		}

		int[][] renderHeights = resolveTileRenderHeights(tileHeights, tile, fallbackPlane);
		if (renderHeights == null
			|| tileSceneX < 0 || tileSceneY < 0
			|| (tileSceneX + 1) >= renderHeights.length
			|| renderHeights[tileSceneX] == null
			|| renderHeights[tileSceneX + 1] == null
			|| (tileSceneY + 1) >= renderHeights[tileSceneX].length
			|| (tileSceneY + 1) >= renderHeights[tileSceneX + 1].length)
		{
			return stats;
		}

		final int tileSize = Perspective.LOCAL_TILE_SIZE;
		final int localX0 = tileSceneX * tileSize;
		final int localY0 = tileSceneY * tileSize;
		final int localX1 = localX0 + tileSize;
		final int localY1 = localY0 + tileSize;

		final int swHeight = renderHeights[tileSceneX][tileSceneY];
		final int seHeight = renderHeights[tileSceneX + 1][tileSceneY];
		final int neHeight = renderHeights[tileSceneX + 1][tileSceneY + 1];
		final int nwHeight = renderHeights[tileSceneX][tileSceneY + 1];

		boolean[] valid = new boolean[4];

		valid[0] = true;
		valid[1] = true;
		valid[2] = true;
		valid[3] = true;

		int swIndex = (tileSceneY * gridWidth) + tileSceneX;
		int seIndex = swIndex + 1;
		int nwIndex = ((tileSceneY + 1) * gridWidth) + tileSceneX;
		int neIndex = nwIndex + 1;
		populateTerrainTileVertexColors(tile, swIndex, seIndex, neIndex, nwIndex, nativeTerrainTileColorScratch);
		boolean relightingEnabled = isNativeLightingEnabled();
		if (relightingEnabled)
		{
			float light00 = computeHeightGridVertexLighting(renderHeights, tileSceneX, tileSceneY);
			float light10 = computeHeightGridVertexLighting(renderHeights, tileSceneX + 1, tileSceneY);
			float light11 = computeHeightGridVertexLighting(renderHeights, tileSceneX + 1, tileSceneY + 1);
			float light01 = computeHeightGridVertexLighting(renderHeights, tileSceneX, tileSceneY + 1);
			scaleTerrainTileVertexColor(nativeTerrainTileColorScratch, 0, light00);
			scaleTerrainTileVertexColor(nativeTerrainTileColorScratch, 3, light10);
			scaleTerrainTileVertexColor(nativeTerrainTileColorScratch, 6, light11);
			scaleTerrainTileVertexColor(nativeTerrainTileColorScratch, 9, light01);
		}

		float textureSlot = resolveSceneTileTextureSlot(tile, textureProvider);
		int textureTintRgb = resolveSceneTileTextureTintRgb(tile, textureProvider);
		float textureTintR = textureTintRgb >= 0 ? ((textureTintRgb >> 16) & 0xFF) / 255f : 1f;
		float textureTintG = textureTintRgb >= 0 ? ((textureTintRgb >> 8) & 0xFF) / 255f : 1f;
		float textureTintB = textureTintRgb >= 0 ? (textureTintRgb & 0xFF) / 255f : 1f;
		if (textureSlot > 0f || textureTintRgb >= 0)
		{
			stats.texturedTriangleCount++;
		}

		if (valid[2] && valid[3] && valid[1])
		{
			stats.cursor = appendProjectedTileTriangle(stats.cursor,
				localX1, localY1, neHeight, 1f, 1f,
				localX0, localY1, nwHeight, 0f, 1f,
				localX1, localY0, seHeight, 1f, 0f,
				textureSlot, textureTintR, textureTintG, textureTintB,
				nativeTerrainTileColorScratch[6], nativeTerrainTileColorScratch[7], nativeTerrainTileColorScratch[8],
				nativeTerrainTileColorScratch[9], nativeTerrainTileColorScratch[10], nativeTerrainTileColorScratch[11],
				nativeTerrainTileColorScratch[3], nativeTerrainTileColorScratch[4], nativeTerrainTileColorScratch[5]);
			stats.triangleCount++;
		}

		if (valid[0] && valid[1] && valid[3])
		{
			stats.cursor = appendProjectedTileTriangle(stats.cursor,
				localX0, localY0, swHeight, 0f, 0f,
				localX1, localY0, seHeight, 1f, 0f,
				localX0, localY1, nwHeight, 0f, 1f,
				textureSlot, textureTintR, textureTintG, textureTintB,
				nativeTerrainTileColorScratch[0], nativeTerrainTileColorScratch[1], nativeTerrainTileColorScratch[2],
				nativeTerrainTileColorScratch[3], nativeTerrainTileColorScratch[4], nativeTerrainTileColorScratch[5],
				nativeTerrainTileColorScratch[9], nativeTerrainTileColorScratch[10], nativeTerrainTileColorScratch[11]);
			stats.triangleCount++;
		}

		return stats;
	}

	private int appendProjectedTileTriangle(int cursor,
		float ax, float ay, float az, float au, float av,
		float bx, float by, float bz, float bu, float bv,
		float cx, float cy, float cz, float cu, float cv,
		float textureSlot, float textureTintR, float textureTintG, float textureTintB,
		float ar, float ag, float ab,
		float br, float bg, float bb,
		float cr, float cg, float cb)
	{
		cursor = appendNativeTerrainVertex(cursor,
			ax, ay, az,
			au, av, textureSlot,
			applyTextureAwareTint(ar, textureTintR),
			applyTextureAwareTint(ag, textureTintG),
			applyTextureAwareTint(ab, textureTintB),
			1f);
		cursor = appendNativeTerrainVertex(cursor,
			bx, by, bz,
			bu, bv, textureSlot,
			applyTextureAwareTint(br, textureTintR),
			applyTextureAwareTint(bg, textureTintG),
			applyTextureAwareTint(bb, textureTintB),
			1f);
		cursor = appendNativeTerrainVertex(cursor,
			cx, cy, cz,
			cu, cv, textureSlot,
			applyTextureAwareTint(cr, textureTintR),
			applyTextureAwareTint(cg, textureTintG),
			applyTextureAwareTint(cb, textureTintB),
			1f);
		return cursor;
	}

	private boolean projectScenePointToNdc(int localX, int localY, int worldHeight,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		float[] outNdcX, float[] outNdcY, float[] outDepth, int index)
	{
		if (viewportWidth < 1 || viewportHeight < 1)
		{
			return false;
		}

		// Match RuneLite's accepted local-space bounds while allowing near-plane clamping.
		if (localX < -5120 || localY < -5120 || localX > 18432 || localY > 18432)
		{
			return false;
		}

		float dx = localX - cameraX;
		float dy = localY - cameraY;
		float dz = worldHeight - cameraZ;

		float xYaw = (dx * cosYaw) + (dy * sinYaw);
		float yYaw = (dy * cosYaw) - (dx * sinYaw);
		float zPitch = (dz * cosPitch) - (yYaw * sinPitch);
		float cameraDepth = (yYaw * cosPitch) + (dz * sinPitch);
		if (!Float.isFinite(xYaw) || !Float.isFinite(zPitch) || !Float.isFinite(cameraDepth))
		{
			return false;
		}

		if (cameraDepth <= NATIVE_SCENE_PROJECTION_NEAR_CLIP)
		{
			return false;
		}

		float scale = client.getScale();
		if (!Float.isFinite(scale) || scale <= 0f)
		{
			return false;
		}

		float invDepth = 1f / cameraDepth;
		float screenX = (viewportWidth * 0.5f) + ((xYaw * scale) * invDepth) + viewportXOffset;
		float screenY = (viewportHeight * 0.5f) + ((zPitch * scale) * invDepth) + viewportYOffset;
		if (!Float.isFinite(screenX) || !Float.isFinite(screenY))
		{
			return false;
		}

		float sx = screenX - viewportXOffset;
		float sy = screenY - viewportYOffset;
		float invViewportWidth = 1f / viewportWidth;
		float invViewportHeight = 1f / viewportHeight;
		float ndcX = (sx * invViewportWidth * 2f) - 1f;
		float ndcY = 1f - (sy * invViewportHeight * 2f);
		if (!Float.isFinite(ndcX) || !Float.isFinite(ndcY))
		{
			return false;
		}

		if (outNdcX != null)
		{
			if (index < 0 || index >= outNdcX.length)
			{
				return false;
			}
			outNdcX[index] = ndcX;
		}
		if (outNdcY != null)
		{
			if (index < 0 || index >= outNdcY.length)
			{
				return false;
			}
			outNdcY[index] = ndcY;
		}
		if (outDepth != null)
		{
			if (index < 0 || index >= outDepth.length)
			{
				return false;
			}
			outDepth[index] = computeProjectedDepthFromCameraDepth(cameraDepth);
		}
		return true;
	}

	private static int[][] resolveTileRenderHeights(int[][][] tileHeights, Tile tile, int fallbackPlane)
	{
		if (tileHeights == null || tileHeights.length == 0)
		{
			return null;
		}

		int renderPlane = fallbackPlane;
		if (tile != null)
		{
			int tileRenderLevel = tile.getRenderLevel();
			if (tileRenderLevel >= 0 && tileRenderLevel < tileHeights.length)
			{
				renderPlane = tileRenderLevel;
			}
		}
		renderPlane = clampInt(renderPlane, 0, tileHeights.length - 1);
		int[][] heights = tileHeights[renderPlane];
		if (heights != null)
		{
			return heights;
		}

		int safeFallbackPlane = clampInt(fallbackPlane, 0, tileHeights.length - 1);
		return tileHeights[safeFallbackPlane];
	}

	private TerrainModelBuildStats appendProjectedSceneTileModelTriangles(
		SceneTileModel tileModel, int tileSceneX, int tileSceneY,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int[][] planeHeights, int cursor)
	{
		TerrainModelBuildStats stats = new TerrainModelBuildStats(cursor);
		if (tileModel == null || viewportWidth < 1 || viewportHeight < 1)
		{
			return stats;
		}

		int[] faceX = tileModel.getFaceX();
		int[] faceY = tileModel.getFaceY();
		int[] faceZ = tileModel.getFaceZ();
		int[] vertexX = tileModel.getVertexX();
		int[] vertexY = tileModel.getVertexY();
		int[] vertexZ = tileModel.getVertexZ();
		int[] colorA = tileModel.getTriangleColorA();
		int[] colorB = tileModel.getTriangleColorB();
		int[] colorC = tileModel.getTriangleColorC();
		int[] textureIds = tileModel.getTriangleTextureId();
		if (faceX == null || faceY == null || faceZ == null
			|| vertexX == null || vertexY == null || vertexZ == null
			|| colorA == null || colorB == null || colorC == null)
		{
			return stats;
		}

		int faceCount = Math.min(Math.min(faceX.length, faceY.length), faceZ.length);
		faceCount = Math.min(faceCount, Math.min(colorA.length, Math.min(colorB.length, colorC.length)));
		if (faceCount <= 0)
		{
			return stats;
		}

		final float tileSize = (float) Perspective.LOCAL_TILE_SIZE;
		final float tileOriginX = tileSceneX * tileSize;
		final float tileOriginY = tileSceneY * tileSize;
		boolean relightingEnabled = isNativeLightingEnabled();

		for (int face = 0; face < faceCount; face++)
		{
			int iA = faceX[face];
			int iB = faceY[face];
			int iC = faceZ[face];
			if (iA < 0 || iB < 0 || iC < 0
				|| iA >= vertexX.length || iA >= vertexY.length || iA >= vertexZ.length
				|| iB >= vertexX.length || iB >= vertexY.length || iB >= vertexZ.length
				|| iC >= vertexX.length || iC >= vertexY.length || iC >= vertexZ.length)
			{
				continue;
			}

			int packedA = colorA[face];
			int packedB = colorB[face];
			int packedC = colorC[face];
			if (packedA == 12345678)
			{
				continue;
			}
			if (packedC == -1)
			{
				packedB = packedA;
				packedC = packedA;
			}

			int localXA = vertexX[iA];
			int localYA = vertexZ[iA];
			int worldZA = vertexY[iA];
			int localXB = vertexX[iB];
			int localYB = vertexZ[iB];
			int worldZB = vertexY[iB];
			int localXC = vertexX[iC];
			int localYC = vertexZ[iC];
			int worldZC = vertexY[iC];

			float textureSlot = 0f;
			float textureTintR = 1f;
			float textureTintG = 1f;
			float textureTintB = 1f;
			boolean texturedFace = false;
			if (textureIds != null && face < textureIds.length)
			{
				int textureId = textureIds[face];
				if (textureId >= 0)
				{
					texturedFace = true;
					textureSlot = resolveNativeTextureSlotById(textureId, textureProvider);
					int textureTintRgb = resolveTextureTintRgbById(textureId, textureProvider);
					if (textureTintRgb >= 0)
					{
						textureTintR = ((textureTintRgb >> 16) & 0xFF) / 255f;
						textureTintG = ((textureTintRgb >> 8) & 0xFF) / 255f;
						textureTintB = (textureTintRgb & 0xFF) / 255f;
					}
				}
			}

			float rA;
			float gA;
			float bA;
			float rB;
			float gB;
			float bB;
			float rC;
			float gC;
			float bC;
			if (texturedFace)
			{
				// Mirror RuneLite frag textured path: light = (packedHsl & 0xFFFF) / 127.
				float lightA = clamp01((packedA & 0xFFFF) / 127f);
				float lightB = clamp01((packedB & 0xFFFF) / 127f);
				float lightC = clamp01((packedC & 0xFFFF) / 127f);
				rA = gA = bA = lightA;
				rB = gB = bB = lightB;
				rC = gC = bC = lightC;
			}
			else
			{
				int rgbA = convertPackedHslToRgb(packedA);
				int rgbB = convertPackedHslToRgb(packedB);
				int rgbC = convertPackedHslToRgb(packedC);
				if (rgbA < 0 || rgbB < 0 || rgbC < 0)
				{
					continue;
				}

				rA = (((rgbA >> 16) & 0xFF) / 255f);
				gA = (((rgbA >> 8) & 0xFF) / 255f);
				bA = ((rgbA & 0xFF) / 255f);
				rB = (((rgbB >> 16) & 0xFF) / 255f);
				gB = (((rgbB >> 8) & 0xFF) / 255f);
				bB = ((rgbB & 0xFF) / 255f);
				rC = (((rgbC >> 16) & 0xFF) / 255f);
				gC = (((rgbC >> 8) & 0xFF) / 255f);
				bC = ((rgbC & 0xFF) / 255f);
			}
			if (relightingEnabled)
			{
				float lightA = computeHeightGridLightingBilinear(planeHeights, localXA / tileSize, localYA / tileSize);
				float lightB = computeHeightGridLightingBilinear(planeHeights, localXB / tileSize, localYB / tileSize);
				float lightC = computeHeightGridLightingBilinear(planeHeights, localXC / tileSize, localYC / tileSize);
				rA *= lightA;
				gA *= lightA;
				bA *= lightA;
				rB *= lightB;
				gB *= lightB;
				bB *= lightB;
				rC *= lightC;
				gC *= lightC;
				bC *= lightC;
			}

			float uA = (localXA - tileOriginX) / tileSize * 2f;
			float vA = (localYA - tileOriginY) / tileSize * 2f;
			float uB = (localXB - tileOriginX) / tileSize * 2f;
			float vB = (localYB - tileOriginY) / tileSize * 2f;
			float uC = (localXC - tileOriginX) / tileSize * 2f;
			float vC = (localYC - tileOriginY) / tileSize * 2f;

			stats.cursor = appendNativeTerrainVertex(stats.cursor,
				localXA, localYA, worldZA,
				uA, vA, textureSlot,
				applyTextureAwareTint(rA, textureTintR),
				applyTextureAwareTint(gA, textureTintG),
				applyTextureAwareTint(bA, textureTintB),
				1f);
			stats.cursor = appendNativeTerrainVertex(stats.cursor,
				localXB, localYB, worldZB,
				uB, vB, textureSlot,
				applyTextureAwareTint(rB, textureTintR),
				applyTextureAwareTint(gB, textureTintG),
				applyTextureAwareTint(bB, textureTintB),
				1f);
			stats.cursor = appendNativeTerrainVertex(stats.cursor,
				localXC, localYC, worldZC,
				uC, vC, textureSlot,
				applyTextureAwareTint(rC, textureTintR),
				applyTextureAwareTint(gC, textureTintG),
				applyTextureAwareTint(bC, textureTintB),
				1f);
			stats.triangleCount++;
			if (textureSlot > 0f)
			{
				stats.texturedTriangleCount++;
			}
		}

		return stats;
	}

	private boolean buildNativeTerrainTopDownMesh(int sceneWidth, int sceneHeight, int gridWidth, int[][] planeHeights,
		Tile[][][] sceneTiles, int plane, TextureProvider textureProvider,
		int focusSceneX, int focusSceneY, int cullRadius, String reason)
	{
		if (planeHeights == null)
		{
			return false;
		}

		if (!loggedNativeTerrainTopDownFallbackNotice)
		{
			loggedNativeTerrainTopDownFallbackNotice = true;
			log.info("Native terrain using top-down fallback mesh (reason={})", reason);
		}

		int maxVertexCount = sceneWidth * sceneHeight * 6;
		ensureNativeTerrainVertexCapacity(maxVertexCount * NATIVE_TERRAIN_VERTEX_FLOATS);
		int cursor = 0;
		int texturedTileCount = 0;
		int emittedTerrainTriangleCount = 0;
		nativeSceneDynamicVertexStart = -1;
		nativeSceneDynamicNoDepthVertexStart = -1;
		boolean renderTerrainTiles = isNativeTerrainTilesEnabled();
		boolean renderStaticObjects = config.nativeObjectsEnabled();
		long terrainBuildStartNanos = System.nanoTime();

		if (renderTerrainTiles)
		{
			final int tileSize = Perspective.LOCAL_TILE_SIZE;
			for (int y = 0; y < sceneHeight; y++)
			{
				for (int x = 0; x < sceneWidth; x++)
				{
					if (Math.abs(x - focusSceneX) > cullRadius || Math.abs(y - focusSceneY) > cullRadius)
					{
						continue;
					}

					Tile tile = getSceneTile(sceneTiles, plane, x, y);
					if (tile == null)
					{
						continue;
					}
					SceneTilePaint tilePaint = tile.getSceneTilePaint();
					if (tilePaint == null || tilePaint.getNeColor() == 12345678)
					{
						continue;
					}
					float textureSlot = resolveSceneTileTextureSlot(tile, textureProvider);
					int textureTintRgb = resolveSceneTileTextureTintRgb(tile, textureProvider);
					float textureTintR = textureTintRgb >= 0 ? ((textureTintRgb >> 16) & 0xFF) / 255f : 1f;
					float textureTintG = textureTintRgb >= 0 ? ((textureTintRgb >> 8) & 0xFF) / 255f : 1f;
					float textureTintB = textureTintRgb >= 0 ? (textureTintRgb & 0xFF) / 255f : 1f;
					if (textureTintRgb >= 0)
					{
						texturedTileCount++;
					}

					int localX0 = x * tileSize;
					int localY0 = y * tileSize;
					int localX1 = localX0 + tileSize;
					int localY1 = localY0 + tileSize;
					int swHeight = planeHeights[x][y];
					int seHeight = planeHeights[x + 1][y];
					int neHeight = planeHeights[x + 1][y + 1];
					int nwHeight = planeHeights[x][y + 1];
					int i00 = (y * gridWidth) + x;
					int i10 = i00 + 1;
					int i01 = ((y + 1) * gridWidth) + x;
					int i11 = i01 + 1;

					cursor = appendNativeTerrainTriangleDirect(cursor,
						localX0, localY0, swHeight, i00,
						localX1, localY0, seHeight, i10,
						localX0, localY1, nwHeight, i01,
						0f, 0f,
						1f, 0f,
						0f, 1f,
						textureSlot,
						textureTintR, textureTintG, textureTintB);

					cursor = appendNativeTerrainTriangleDirect(cursor,
						localX1, localY0, seHeight, i10,
						localX1, localY1, neHeight, i11,
						localX0, localY1, nwHeight, i01,
						1f, 0f,
						1f, 1f,
						0f, 1f,
						textureSlot,
						textureTintR, textureTintG, textureTintB);
					emittedTerrainTriangleCount += 2;
				}
			}
		}
		double terrainBuildMs = (System.nanoTime() - terrainBuildStartNanos) / 1_000_000d;

		int staticObjectTriangleCount = 0;
		int staticObjectModelCount = 0;
		int staticObjectTexturedTriangleCount = 0;
		int dynamicEntityTriangleCount = 0;
		int dynamicEntityModelCount = 0;
		int dynamicEntityTexturedTriangleCount = 0;
		int dynamicPlayerEntityCount = 0;
		int dynamicNpcEntityCount = 0;
		double objectBuildMs = 0d;
		double entityBuildMs = 0d;
		emittedRoofTriangles = 0;
		skippedRoofTriangles = 0;
		roofFallbackDisabled = false;
		DepthCameraState depthCamera = captureDepthCameraState();
		int objectCullRadius = Math.min(cullRadius + getNativeObjectCullRadiusBonusTiles(),
			Math.max(sceneWidth, sceneHeight));
		int viewportWidth = client.getViewportWidth();
		int viewportHeight = client.getViewportHeight();
		int viewportXOffset = client.getViewportXOffset();
		int viewportYOffset = client.getViewportYOffset();
		if (viewportWidth < 1 || viewportHeight < 1)
		{
			CanvasMetrics canvasMetrics = computeCanvasMetrics(client.getCanvas());
			viewportWidth = canvasMetrics.widthPixels;
			viewportHeight = canvasMetrics.heightPixels;
			viewportXOffset = 0;
			viewportYOffset = 0;
		}

		if (renderStaticObjects)
		{
			long objectBuildStartNanos = System.nanoTime();
			int staticObjectTriangleBudget = getStaticObjectTriangleBudget();
			Scene scene = client.getScene();

			StaticObjectBuildStats objectStats = appendNativeStaticObjectMeshes(
				scene,
				sceneTiles, plane, sceneWidth, sceneHeight, textureProvider,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				focusSceneX, focusSceneY, objectCullRadius,
				depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
				depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
				cursor, staticObjectTriangleBudget);
			cursor = objectStats.cursor;
			staticObjectTriangleCount += objectStats.triangleCount;
			staticObjectModelCount += objectStats.modelCount;
			staticObjectTexturedTriangleCount += objectStats.texturedTriangleCount;

			if (isNativeRoofObjectsEnabled() && sceneTiles != null && (plane + 1) < sceneTiles.length
				&& staticObjectTriangleCount < staticObjectTriangleBudget)
			{
				int remainingBudget = staticObjectTriangleBudget - staticObjectTriangleCount;
				StaticObjectBuildStats roofStats = buildRoofStaticObjectMeshes(
					scene,
					sceneTiles, plane + 1, sceneWidth, sceneHeight, textureProvider,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					focusSceneX, focusSceneY, objectCullRadius,
					depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
					depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
					cursor, remainingBudget);
				cursor = roofStats.cursor;
				staticObjectTriangleCount += roofStats.triangleCount;
				staticObjectModelCount += roofStats.modelCount;
				staticObjectTexturedTriangleCount += roofStats.texturedTriangleCount;
			}
			logRoofVisibilityState();
			logNativeStaticObjectZoneCacheUsage();
			objectBuildMs = (System.nanoTime() - objectBuildStartNanos) / 1_000_000d;
		}

		if (config.nativeDynamicEntitiesEnabled())
		{
			int dynamicEntityVertexStart = cursor / NATIVE_TERRAIN_VERTEX_FLOATS;
			long entityBuildStartNanos = System.nanoTime();
			int dynamicEntityTriangleBudget = getDynamicEntityTriangleBudget();

			DynamicEntityBuildStats depthTestedStats = appendNativeDynamicEntityMeshes(
				plane, textureProvider,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				focusSceneX, focusSceneY, objectCullRadius,
				depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
				depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
				cursor, dynamicEntityTriangleBudget, false);
			cursor = depthTestedStats.cursor;
			dynamicEntityTriangleCount += depthTestedStats.triangleCount;
			dynamicEntityModelCount += depthTestedStats.modelCount;
			dynamicEntityTexturedTriangleCount += depthTestedStats.texturedTriangleCount;
			dynamicPlayerEntityCount += depthTestedStats.playerEntityCount;
			dynamicNpcEntityCount += depthTestedStats.npcEntityCount;

			int remainingTriangleBudget = Math.max(0, dynamicEntityTriangleBudget - depthTestedStats.triangleCount);
			if (remainingTriangleBudget > 0)
			{
				int noDepthVertexStart = cursor / NATIVE_TERRAIN_VERTEX_FLOATS;
				DynamicEntityBuildStats noDepthStats = appendNativeDynamicEntityMeshes(
					plane, textureProvider,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					focusSceneX, focusSceneY, objectCullRadius,
					depthCamera.cameraX, depthCamera.cameraY, depthCamera.cameraZ,
					depthCamera.sinYaw, depthCamera.cosYaw, depthCamera.sinPitch, depthCamera.cosPitch,
					cursor, remainingTriangleBudget, true);
				cursor = noDepthStats.cursor;
				dynamicEntityTriangleCount += noDepthStats.triangleCount;
				dynamicEntityModelCount += noDepthStats.modelCount;
				dynamicEntityTexturedTriangleCount += noDepthStats.texturedTriangleCount;
				dynamicPlayerEntityCount += noDepthStats.playerEntityCount;
				dynamicNpcEntityCount += noDepthStats.npcEntityCount;
				if (noDepthStats.triangleCount > 0)
				{
					nativeSceneDynamicNoDepthVertexStart = noDepthVertexStart;
				}
			}

			entityBuildMs = (System.nanoTime() - entityBuildStartNanos) / 1_000_000d;
			nativeSceneDynamicVertexStart = dynamicEntityTriangleCount > 0 ? dynamicEntityVertexStart : -1;
		}

		nativeTerrainVertexCount = cursor / NATIVE_TERRAIN_VERTEX_FLOATS;
		updateSourceSceneBuildMetrics(terrainBuildMs, objectBuildMs, entityBuildMs, nativeTerrainVertexCount,
			emittedTerrainTriangleCount, staticObjectTriangleCount, staticObjectModelCount,
			dynamicEntityTriangleCount, dynamicEntityModelCount, dynamicPlayerEntityCount, dynamicNpcEntityCount,
			nativeTerrainTextureSliceCount);
		logTerrainPreviewMessage(String.format(
			"Native terrain top-down mesh: vertices=%d terrainTriangles=%d objectTriangles=%d objectTexturedTriangles=%d objectModels=%d entityTriangles=%d entityTexturedTriangles=%d entityModels=%d players=%d npcs=%d scene=%dx%d texturedTiles=%d atlasSlices=%d terrainMs=%.2f objectMs=%.2f entityMs=%.2f",
			nativeTerrainVertexCount, emittedTerrainTriangleCount, staticObjectTriangleCount, staticObjectTexturedTriangleCount, staticObjectModelCount,
			dynamicEntityTriangleCount, dynamicEntityTexturedTriangleCount, dynamicEntityModelCount, dynamicPlayerEntityCount, dynamicNpcEntityCount,
			sceneWidth, sceneHeight, texturedTileCount, nativeTerrainTextureSliceCount, terrainBuildMs, objectBuildMs, entityBuildMs));
		if (staticObjectTriangleCount > 0 && !loggedNativeStaticObjectsNotice)
		{
			loggedNativeStaticObjectsNotice = true;
			log.info("Native static objects active: triangles={} texturedTriangles={} models={} budget={}",
				staticObjectTriangleCount, staticObjectTexturedTriangleCount, staticObjectModelCount, getStaticObjectTriangleBudget());
		}
		if (dynamicEntityTriangleCount > 0 && !loggedNativeDynamicEntitiesNotice)
		{
			loggedNativeDynamicEntitiesNotice = true;
			log.info("Native dynamic entities active: triangles={} texturedTriangles={} models={} players={} npcs={} budget={}",
				dynamicEntityTriangleCount, dynamicEntityTexturedTriangleCount, dynamicEntityModelCount,
				dynamicPlayerEntityCount, dynamicNpcEntityCount, getDynamicEntityTriangleBudget());
		}
		return nativeTerrainVertexCount > 0;
	}

	private int appendNativeTerrainTriangleDirect(int cursor,
		float x0, float y0, float z0, int i0,
		float x1, float y1, float z1, int i1,
		float x2, float y2, float z2, int i2,
		float u0, float v0,
		float u1, float v1,
		float u2, float v2,
		float textureSlot,
		float textureTintR, float textureTintG, float textureTintB)
	{
		cursor = appendNativeTerrainVertex(cursor, x0, y0,
			z0,
			u0, v0, textureSlot,
			applyTextureAwareTint(nativeTerrainColorR[i0], textureTintR),
			applyTextureAwareTint(nativeTerrainColorG[i0], textureTintG),
			applyTextureAwareTint(nativeTerrainColorB[i0], textureTintB),
			1f);
		cursor = appendNativeTerrainVertex(cursor, x1, y1,
			z1,
			u1, v1, textureSlot,
			applyTextureAwareTint(nativeTerrainColorR[i1], textureTintR),
			applyTextureAwareTint(nativeTerrainColorG[i1], textureTintG),
			applyTextureAwareTint(nativeTerrainColorB[i1], textureTintB),
			1f);
		cursor = appendNativeTerrainVertex(cursor, x2, y2,
			z2,
			u2, v2, textureSlot,
			applyTextureAwareTint(nativeTerrainColorR[i2], textureTintR),
			applyTextureAwareTint(nativeTerrainColorG[i2], textureTintG),
			applyTextureAwareTint(nativeTerrainColorB[i2], textureTintB),
			1f);
		return cursor;
	}

	private static float applyTextureAwareTint(float shadedColorChannel, float textureTintChannel)
	{
		float tinted = shadedColorChannel * (0.70f + (0.30f * clamp01(textureTintChannel)));
		return clamp01(tinted);
	}

	private void populateTerrainTileVertexColors(Tile tile, int swIndex, int seIndex, int neIndex, int nwIndex, float[] outColors)
	{
		if (outColors == null || outColors.length < 12)
		{
			return;
		}

		setTerrainVertexColorFromSource(swIndex, nativeTerrainColorR[swIndex], nativeTerrainColorG[swIndex], nativeTerrainColorB[swIndex], outColors, 0);
		setTerrainVertexColorFromSource(seIndex, nativeTerrainColorR[seIndex], nativeTerrainColorG[seIndex], nativeTerrainColorB[seIndex], outColors, 3);
		setTerrainVertexColorFromSource(neIndex, nativeTerrainColorR[neIndex], nativeTerrainColorG[neIndex], nativeTerrainColorB[neIndex], outColors, 6);
		setTerrainVertexColorFromSource(nwIndex, nativeTerrainColorR[nwIndex], nativeTerrainColorG[nwIndex], nativeTerrainColorB[nwIndex], outColors, 9);

		if (tile == null)
		{
			return;
		}

		SceneTilePaint paint = tile.getSceneTilePaint();
		if (paint == null)
		{
			return;
		}

		setTerrainVertexColorFromPackedHsl(swIndex, paint.getSwColor(), outColors, 0);
		setTerrainVertexColorFromPackedHsl(seIndex, paint.getSeColor(), outColors, 3);
		setTerrainVertexColorFromPackedHsl(neIndex, paint.getNeColor(), outColors, 6);
		setTerrainVertexColorFromPackedHsl(nwIndex, paint.getNwColor(), outColors, 9);
	}

	private void setTerrainVertexColorFromPackedHsl(int vertexIndex, int packedHsl, float[] outColors, int offset)
	{
		if (packedHsl < 0 || packedHsl == 12345678)
		{
			return;
		}

		int rgb = convertPackedHslToRgb(packedHsl);
		if (rgb < 0)
		{
			return;
		}

		float r = ((rgb >> 16) & 0xFF) / 255f;
		float g = ((rgb >> 8) & 0xFF) / 255f;
		float b = (rgb & 0xFF) / 255f;
		setTerrainVertexColorFromSource(vertexIndex, r, g, b, outColors, offset);
	}

	private void setTerrainVertexColorFromSource(int vertexIndex, float r, float g, float b, float[] outColors, int offset)
	{
		if (outColors == null || outColors.length < (offset + 3))
		{
			return;
		}

		outColors[offset] = clamp01(r);
		outColors[offset + 1] = clamp01(g);
		outColors[offset + 2] = clamp01(b);
	}

	private static void scaleTerrainTileVertexColor(float[] colors, int offset, float factor)
	{
		if (colors == null || colors.length < (offset + 3))
		{
			return;
		}

		float safeFactor = Float.isFinite(factor) ? Math.max(0f, factor) : 1f;
		colors[offset] = clamp01(colors[offset] * safeFactor);
		colors[offset + 1] = clamp01(colors[offset + 1] * safeFactor);
		colors[offset + 2] = clamp01(colors[offset + 2] * safeFactor);
	}

	private int appendNativeTerrainVertex(int cursor, float x, float y, float z,
		float u, float v, float textureSlot,
		float r, float g, float b, float alpha)
	{
		return appendNativeTerrainVertex(cursor,
			x, y, z,
			u, v, textureSlot, 0f,
			r, g, b, alpha);
	}

	private int appendNativeTerrainVertex(int cursor, float x, float y, float z,
		float u, float v, float textureSlot, float depthBias,
		float r, float g, float b, float alpha)
	{
		if (cursor + NATIVE_TERRAIN_VERTEX_FLOATS > nativeTerrainVertices.length)
		{
			ensureNativeTerrainVertexCapacity(cursor + (NATIVE_TERRAIN_VERTEX_FLOATS * 4096));
		}

		nativeTerrainVertices[cursor++] = Float.isFinite(x) ? x : 0f;
		nativeTerrainVertices[cursor++] = Float.isFinite(y) ? y : 0f;
		nativeTerrainVertices[cursor++] = Float.isFinite(z) ? z : 0f;
		nativeTerrainVertices[cursor++] = Float.isFinite(u) ? u : 0f;
		nativeTerrainVertices[cursor++] = Float.isFinite(v) ? v : 0f;
		nativeTerrainVertices[cursor++] = textureSlot;
		nativeTerrainVertices[cursor++] = Float.isFinite(depthBias) ? depthBias : 0f;
		nativeTerrainVertices[cursor++] = clamp01(r);
		nativeTerrainVertices[cursor++] = clamp01(g);
		nativeTerrainVertices[cursor++] = clamp01(b);
		nativeTerrainVertices[cursor++] = clamp01(alpha);
		return cursor;
	}

	private int getNativeSceneCullRadiusTiles()
	{
		int configured = config.nativeSceneCullRadiusTiles();
		if (configured <= 0)
		{
			return DEFAULT_NATIVE_SCENE_CULL_RADIUS_TILES;
		}

		return clampInt(configured, MIN_NATIVE_SCENE_CULL_RADIUS_TILES, MAX_NATIVE_SCENE_CULL_RADIUS_TILES);
	}

	private int getNativeObjectCullRadiusBonusTiles()
	{
		int configured = config.nativeObjectCullRadiusBonusTiles();
		if (configured < 0)
		{
			return DEFAULT_NATIVE_SCENE_OBJECT_CULL_RADIUS_BONUS_TILES;
		}

		return clampInt(configured,
			MIN_NATIVE_SCENE_OBJECT_CULL_RADIUS_BONUS_TILES,
			MAX_NATIVE_SCENE_OBJECT_CULL_RADIUS_BONUS_TILES);
	}

	private boolean isNativeTextureSamplingEnabled()
	{
		return config.nativeTextureSamplingEnabled();
	}

	private boolean isNativeLightingEnabled()
	{
		return config.nativeLightingEnabled();
	}

	private float getNativeAmbientLightFactor()
	{
		return clampFloat(config.nativeAmbientLightPercent() / 100f, 0f, 2f);
	}

	private float getNativeDiffuseLightFactor()
	{
		return clampFloat(config.nativeDiffuseLightPercent() / 100f, 0f, 2f);
	}

	private float computeLightingFactorFromLambert(float lambert)
	{
		if (!isNativeLightingEnabled())
		{
			return 1f;
		}

		float ambient = getNativeAmbientLightFactor();
		float diffuse = getNativeDiffuseLightFactor();
		return clampFloat(ambient + (diffuse * clamp01(lambert)), 0f, 2f);
	}

	private static float computeLambertFromNormal(float nx, float ny, float nz)
	{
		float lengthSquared = (nx * nx) + (ny * ny) + (nz * nz);
		if (lengthSquared <= 1e-6f || !Float.isFinite(lengthSquared))
		{
			return 0.5f;
		}

		float invLength = (float) (1.0 / Math.sqrt(lengthSquared));
		float nnx = nx * invLength;
		float nny = ny * invLength;
		float nnz = nz * invLength;
		float lambert = (nnx * NATIVE_LIGHT_DIR_X) + (nny * NATIVE_LIGHT_DIR_Y) + (nnz * NATIVE_LIGHT_DIR_Z);
		return Math.max(0f, lambert);
	}

	private static float computeLambertFromTriangle(float ax, float ay, float az,
		float bx, float by, float bz,
		float cx, float cy, float cz)
	{
		float e1x = bx - ax;
		float e1y = by - ay;
		float e1z = bz - az;
		float e2x = cx - ax;
		float e2y = cy - ay;
		float e2z = cz - az;
		float nx = (e1y * e2z) - (e1z * e2y);
		float ny = (e1z * e2x) - (e1x * e2z);
		float nz = (e1x * e2y) - (e1y * e2x);
		return computeLambertFromNormal(nx, ny, nz);
	}

	private float computeHeightGridVertexLighting(int[][] planeHeights, int gridX, int gridY)
	{
		if (planeHeights == null || planeHeights.length == 0 || planeHeights[0] == null || planeHeights[0].length == 0)
		{
			return 1f;
		}

		int maxX = planeHeights.length - 1;
		int maxY = planeHeights[0].length - 1;
		int gx = clampInt(gridX, 0, maxX);
		int gy = clampInt(gridY, 0, maxY);
		int x0 = clampInt(gx - 1, 0, maxX);
		int x1 = clampInt(gx + 1, 0, maxX);
		int y0 = clampInt(gy - 1, 0, maxY);
		int y1 = clampInt(gy + 1, 0, maxY);

		float tileSize = (float) Perspective.LOCAL_TILE_SIZE;
		float dhdx = (planeHeights[x1][gy] - planeHeights[x0][gy]) / Math.max(tileSize, (x1 - x0) * tileSize);
		float dhdy = (planeHeights[gx][y1] - planeHeights[gx][y0]) / Math.max(tileSize, (y1 - y0) * tileSize);
		float lambert = computeLambertFromNormal(-dhdx, -dhdy, 1f);
		return computeLightingFactorFromLambert(lambert);
	}

	private float computeHeightGridLightingBilinear(int[][] planeHeights, float gridX, float gridY)
	{
		if (planeHeights == null || planeHeights.length == 0 || planeHeights[0] == null || planeHeights[0].length == 0)
		{
			return 1f;
		}

		int maxX = planeHeights.length - 1;
		int maxY = planeHeights[0].length - 1;
		float clampedX = clampFloat(gridX, 0f, maxX);
		float clampedY = clampFloat(gridY, 0f, maxY);
		int x0 = (int) Math.floor(clampedX);
		int y0 = (int) Math.floor(clampedY);
		int x1 = Math.min(maxX, x0 + 1);
		int y1 = Math.min(maxY, y0 + 1);
		float tx = clampedX - x0;
		float ty = clampedY - y0;

		float l00 = computeHeightGridVertexLighting(planeHeights, x0, y0);
		float l10 = computeHeightGridVertexLighting(planeHeights, x1, y0);
		float l01 = computeHeightGridVertexLighting(planeHeights, x0, y1);
		float l11 = computeHeightGridVertexLighting(planeHeights, x1, y1);
		float lx0 = l00 + ((l10 - l00) * tx);
		float lx1 = l01 + ((l11 - l01) * tx);
		return lx0 + ((lx1 - lx0) * ty);
	}

	private boolean isNativeTerrainTilesEnabled()
	{
		return config.nativeTerrainTilesEnabled();
	}

	private boolean isNativeRoofObjectsEnabled()
	{
		return config.nativeRoofObjectsEnabled();
	}

	private boolean isNativeDynamicEntitiesEnabled()
	{
		return config.nativeDynamicEntitiesEnabled();
	}

	private boolean isNativePlayerEntitiesEnabled()
	{
		return config.nativePlayerEntitiesEnabled();
	}

	private boolean isNativeNpcEntitiesEnabled()
	{
		return config.nativeNpcEntitiesEnabled();
	}

	private boolean isNativeTopDownFallbackEnabled()
	{
		return config.nativeTopDownFallbackEnabled();
	}

	private boolean isNativeStaticObjectZoneCacheFullRebuildEnabled()
	{
		return config.nativeStaticObjectZoneCacheFullRebuildEnabled();
	}

	private int getStaticObjectTriangleBudget()
	{
		int configuredBudget = config.nativeStaticObjectTriangleBudget();
		if (configuredBudget <= 0)
		{
			return DEFAULT_STATIC_OBJECT_TRIANGLES_PER_FRAME;
		}

		configuredBudget = clampInt(configuredBudget,
			MIN_STATIC_OBJECT_TRIANGLES_PER_FRAME,
			MAX_STATIC_OBJECT_TRIANGLES_PER_FRAME);

		return getStaticObjectTriangleBudgetWithWarmup(configuredBudget);
	}

	private int getNativeSceneWarmupFrameLimit()
	{
		return clampInt(config.nativeSceneWarmupFrames(), 0, 600);
	}

	private int getNativeSceneTransitionGraceMs()
	{
		return clampInt(config.nativeSceneTransitionGraceMs(), 0, 2000);
	}

	private int getNativeSceneWarmupStaticObjectMultiplierPercent()
	{
		return clampInt(config.nativeSceneWarmupStaticBudgetMultiplierPercent(), 100, 300);
	}

	private int getStaticObjectTriangleBudgetWithWarmup(int configuredBudget)
	{
		if (nativeSceneWarmupFramesRemaining <= 0)
		{
			return configuredBudget;
		}

		int multiplier = getNativeSceneWarmupStaticObjectMultiplierPercent();
		int boostedBudget = (int) Math.round(configuredBudget * (multiplier / 100.0d));
		return clampInt(boostedBudget, MIN_STATIC_OBJECT_TRIANGLES_PER_FRAME, MAX_STATIC_OBJECT_TRIANGLES_PER_FRAME);
	}

	private int getDynamicEntityTriangleBudget()
	{
		int configuredBudget = config.nativeDynamicEntityTriangleBudget();
		if (configuredBudget <= 0)
		{
			return DEFAULT_DYNAMIC_ENTITY_TRIANGLES_PER_FRAME;
		}

		return clampInt(configuredBudget,
			MIN_DYNAMIC_ENTITY_TRIANGLES_PER_FRAME,
			MAX_DYNAMIC_ENTITY_TRIANGLES_PER_FRAME);
	}

	private StaticObjectBuildStats appendNativeStaticObjectMeshes(Scene scene, Tile[][][] sceneTiles, int plane, int sceneWidth, int sceneHeight,
		TextureProvider textureProvider,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		int focusSceneX, int focusSceneY, int cullRadius,
		float cameraX, float cameraY, float cameraZ,
		float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		int cursor, int triangleBudget)
	{
		return appendNativeStaticObjectMeshes(
			scene,
			sceneTiles, plane, sceneWidth, sceneHeight, textureProvider,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			focusSceneX, focusSceneY, cullRadius,
			cameraX, cameraY, cameraZ,
			sinYaw, cosYaw, sinPitch, cosPitch,
			cursor, triangleBudget, null, false);
	}

	private StaticObjectBuildStats appendNativeStaticObjectMeshes(Scene scene, Tile[][][] sceneTiles, int plane, int sceneWidth, int sceneHeight,
		TextureProvider textureProvider,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		int focusSceneX, int focusSceneY, int cullRadius,
		float cameraX, float cameraY, float cameraZ,
		float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		int cursor, int triangleBudget, Set<Integer> visibleTiles, boolean countOnly)
	{
		if (sceneTiles == null || plane < 0 || plane >= sceneTiles.length || viewportWidth < 1 || viewportHeight < 1)
		{
			return new StaticObjectBuildStats(cursor);
		}

		if (countOnly || visibleTiles != null || isNativeStaticObjectZoneCacheFullRebuildEnabled())
		{
			return appendNativeStaticObjectMeshesFullRebuild(
				scene, sceneTiles, plane, sceneWidth, sceneHeight, textureProvider,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				focusSceneX, focusSceneY, cullRadius,
				cameraX, cameraY, cameraZ,
				sinYaw, cosYaw, sinPitch, cosPitch,
				cursor, triangleBudget, visibleTiles, countOnly);
		}

		return appendNativeStaticObjectMeshesWithZoneCache(
			scene, sceneTiles, plane, sceneWidth, sceneHeight, textureProvider,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			focusSceneX, focusSceneY, cullRadius,
			cameraX, cameraY, cameraZ,
			sinYaw, cosYaw, sinPitch, cosPitch,
			cursor, triangleBudget);
	}

	private StaticObjectBuildStats buildRoofStaticObjectMeshes(Scene scene, Tile[][][] sceneTiles, int plane, int sceneWidth, int sceneHeight,
		TextureProvider textureProvider,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		int focusSceneX, int focusSceneY, int cullRadius,
		float cameraX, float cameraY, float cameraZ,
		float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		int cursor, int triangleBudget)
	{
		if (sceneTiles == null || plane < 0 || plane >= sceneTiles.length || viewportWidth < 1 || viewportHeight < 1
			|| sceneWidth < 1 || sceneHeight < 1 || triangleBudget <= 0 || !preSceneVisibleTilesAvailable || preSceneVisibleTiles == null)
		{
			roofFallbackDisabled = !preSceneVisibleTilesAvailable;
			return new StaticObjectBuildStats(cursor);
		}

		roofFallbackDisabled = false;

		StaticObjectBuildStats totalRoofStats = appendNativeStaticObjectMeshes(
			scene, sceneTiles, plane, sceneWidth, sceneHeight, textureProvider,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			focusSceneX, focusSceneY, cullRadius,
			cameraX, cameraY, cameraZ,
			sinYaw, cosYaw, sinPitch, cosPitch,
			cursor, Integer.MAX_VALUE, null, true);
		StaticObjectBuildStats visibleRoofStats = appendNativeStaticObjectMeshes(
			scene, sceneTiles, plane, sceneWidth, sceneHeight, textureProvider,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			focusSceneX, focusSceneY, cullRadius,
			cameraX, cameraY, cameraZ,
			sinYaw, cosYaw, sinPitch, cosPitch,
			cursor, Integer.MAX_VALUE, preSceneVisibleTiles, true);

		int totalRoofTriangles = totalRoofStats.triangleCount;
		int visibleRoofTriangles = visibleRoofStats.triangleCount;
		emittedRoofTriangles = 0;
		skippedRoofTriangles = Math.max(0, totalRoofTriangles - visibleRoofTriangles);

		if (visibleRoofTriangles <= 0)
		{
			return new StaticObjectBuildStats(cursor);
		}

		int roofBudget = Math.min(triangleBudget, visibleRoofTriangles);
		if (roofBudget <= 0)
		{
			return new StaticObjectBuildStats(cursor);
		}

		StaticObjectBuildStats roofStats = appendNativeStaticObjectMeshes(
			scene, sceneTiles, plane, sceneWidth, sceneHeight, textureProvider,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			focusSceneX, focusSceneY, cullRadius,
			cameraX, cameraY, cameraZ,
			sinYaw, cosYaw, sinPitch, cosPitch,
			cursor, roofBudget, preSceneVisibleTiles, false);
		emittedRoofTriangles = roofStats.triangleCount;
		skippedRoofTriangles = Math.max(0, skippedRoofTriangles + (visibleRoofTriangles - emittedRoofTriangles));
		return roofStats;
	}

	private StaticObjectBuildStats appendNativeStaticObjectMeshesFullRebuild(Scene scene, Tile[][][] sceneTiles, int plane, int sceneWidth, int sceneHeight,
		TextureProvider textureProvider,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		int focusSceneX, int focusSceneY, int cullRadius,
		float cameraX, float cameraY, float cameraZ,
		float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		int cursor, int triangleBudget, Set<Integer> visibleTiles, boolean countOnly)
	{
		StaticObjectBuildStats stats = new StaticObjectBuildStats(cursor);
		if (sceneTiles == null || plane < 0 || plane >= sceneTiles.length || viewportWidth < 1 || viewportHeight < 1)
		{
			return stats;
		}

		Tile[][] planeTiles = sceneTiles[plane];
		if (planeTiles == null)
		{
			return stats;
		}

		int maxX = Math.min(sceneWidth, planeTiles.length);
		int maxY = sceneHeight;
		if (maxX <= 0 || maxY <= 0)
		{
			return stats;
		}

		float invViewportWidth = 1f / Math.max(1, viewportWidth);
		float invViewportHeight = 1f / Math.max(1, viewportHeight);

		int clampedFocusX = clampInt(focusSceneX, 0, maxX - 1);
		int clampedFocusY = clampInt(focusSceneY, 0, maxY - 1);
		if (!countOnly)
		{
			fullRebuildFallbackUsedThisFrame = true;
			dirtyZones.clear();
			dirtyZoneGeneration.clear();
		}
		for (int radius = 0; radius <= cullRadius && stats.triangleCount < triangleBudget; radius++)
		{
			int minX = Math.max(0, clampedFocusX - radius);
			int maxRingX = Math.min(maxX - 1, clampedFocusX + radius);
			int minY = Math.max(0, clampedFocusY - radius);
			int maxRingY = Math.min(maxY - 1, clampedFocusY + radius);

			for (int y = minY; y <= maxRingY && stats.triangleCount < triangleBudget; y++)
			{
				for (int x = minX; x <= maxRingX; x++)
				{
					if (visibleTiles != null && !isRoofTileVisible(visibleTiles, x, y))
					{
						continue;
					}
					stats = appendStaticObjectsFromSceneTile(stats, planeTiles, x, y,
						viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
						invViewportWidth, invViewportHeight,
						cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
						textureProvider, triangleBudget, countOnly);
				}
			}
		}

		if (!countOnly && stats.triangleCount >= triangleBudget && !loggedNativeStaticObjectCapNotice)
		{
			loggedNativeStaticObjectCapNotice = true;
			log.warn("Native static object triangle cap reached ({}); skipping remaining objects this frame",
				triangleBudget);
		}

		return stats;
	}

	private StaticObjectBuildStats appendNativeStaticObjectMeshesWithZoneCache(Scene scene, Tile[][][] sceneTiles, int plane, int sceneWidth, int sceneHeight,
		TextureProvider textureProvider,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		int focusSceneX, int focusSceneY, int cullRadius,
		float cameraX, float cameraY, float cameraZ,
		float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		int cursor, int triangleBudget)
	{
		StaticObjectBuildStats stats = new StaticObjectBuildStats(cursor);
		if (sceneTiles == null || plane < 0 || plane >= sceneTiles.length || viewportWidth < 1 || viewportHeight < 1)
		{
			return stats;
		}

		Tile[][] planeTiles = sceneTiles[plane];
		if (planeTiles == null)
		{
			return stats;
		}

		int maxX = Math.min(sceneWidth, planeTiles.length);
		int maxY = sceneHeight;
		if (maxX <= 0 || maxY <= 0)
		{
			return stats;
		}

		float invViewportWidth = 1f / Math.max(1, viewportWidth);
		float invViewportHeight = 1f / Math.max(1, viewportHeight);

		int clampedFocusX = clampInt(focusSceneX, 0, maxX - 1);
		int clampedFocusY = clampInt(focusSceneY, 0, maxY - 1);
		boolean forceFullRebuild = nativeStaticObjectZoneCache.isEmpty();
		if (forceFullRebuild)
		{
			fullRebuildFallbackUsedThisFrame = true;
		}

		HashSet<Long> processedZoneKeys = new HashSet<>();
		for (int radius = 0; radius <= cullRadius && stats.triangleCount < triangleBudget; radius++)
		{
			int minX = Math.max(0, clampedFocusX - radius);
			int maxRingX = Math.min(maxX - 1, clampedFocusX + radius);
			int minY = Math.max(0, clampedFocusY - radius);
			int maxRingY = Math.min(maxY - 1, clampedFocusY + radius);

			for (int y = minY; y <= maxRingY && stats.triangleCount < triangleBudget; y++)
			{
				stats = appendStaticObjectsFromSceneZone(stats, scene, plane, planeTiles, minX, y,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					invViewportWidth, invViewportHeight,
					cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
					textureProvider, triangleBudget, processedZoneKeys, forceFullRebuild, maxX, maxY);
				if (stats.triangleCount >= triangleBudget)
				{
					break;
				}
				if (maxRingX != minX)
				{
					stats = appendStaticObjectsFromSceneZone(stats, scene, plane, planeTiles, maxRingX, y,
						viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
						invViewportWidth, invViewportHeight,
						cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
						textureProvider, triangleBudget, processedZoneKeys, forceFullRebuild, maxX, maxY);
					if (stats.triangleCount >= triangleBudget)
					{
						break;
					}
				}
			}

			for (int x = minX + 1; x <= (maxRingX - 1) && stats.triangleCount < triangleBudget; x++)
			{
				stats = appendStaticObjectsFromSceneZone(stats, scene, plane, planeTiles, x, minY,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					invViewportWidth, invViewportHeight,
					cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
					textureProvider, triangleBudget, processedZoneKeys, forceFullRebuild, maxX, maxY);
				if (stats.triangleCount >= triangleBudget)
				{
					break;
				}
				if (maxRingY != minY)
				{
					stats = appendStaticObjectsFromSceneZone(stats, scene, plane, planeTiles, x, maxRingY,
						viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
						invViewportWidth, invViewportHeight,
						cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
						textureProvider, triangleBudget, processedZoneKeys, forceFullRebuild, maxX, maxY);
				}
			}
		}

		if (stats.triangleCount >= triangleBudget && !loggedNativeStaticObjectCapNotice)
		{
			loggedNativeStaticObjectCapNotice = true;
			log.warn("Native static object triangle cap reached ({}); skipping remaining objects this frame",
				triangleBudget);
		}

		return stats;
	}

	private StaticObjectBuildStats appendStaticObjectsFromSceneZone(StaticObjectBuildStats stats, Scene scene, int plane, Tile[][] planeTiles,
		int tileX, int tileY,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float invViewportWidth, float invViewportHeight,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int triangleBudget, HashSet<Long> processedZoneKeys, boolean forceFullRebuild, int maxX, int maxY)
	{
		if (stats.triangleCount >= triangleBudget || planeTiles == null
			|| tileX < 0 || tileY < 0 || tileX >= maxX || tileY >= maxY)
		{
			return stats;
		}

		int zoneX = tileX / NATIVE_SCENE_OBJECT_ZONE_SIZE;
		int zoneY = tileY / NATIVE_SCENE_OBJECT_ZONE_SIZE;
		long zoneKey = makeZoneKey(scene, plane, makePackedZoneCoordinate(zoneX, zoneY));
		if (!processedZoneKeys.add(zoneKey))
		{
			return stats;
		}

		NativeStaticObjectZoneCacheEntry cacheEntry = nativeStaticObjectZoneCache.get(zoneKey);
		Integer dirtyZoneSceneGeneration = dirtyZoneGeneration.get(zoneKey);
		if (dirtyZoneSceneGeneration != null && dirtyZoneSceneGeneration != sceneGeneration)
		{
			dirtyZones.remove(zoneKey);
			dirtyZoneGeneration.remove(zoneKey);
			dirtyZoneSceneGeneration = null;
		}

		boolean zoneNeedsRebuild = forceFullRebuild
			|| cacheEntry == null
			|| cacheEntry.buildGeneration != sceneGeneration
			|| dirtyZones.contains(zoneKey)
			|| dirtyZoneSceneGeneration != null;

		if (!zoneNeedsRebuild && cacheEntry != null)
		{
			if (cacheEntry.triangleCount <= 0)
			{
				nativeStaticObjectZoneCacheReusedThisFrame++;
				dirtyZones.remove(zoneKey);
				dirtyZoneGeneration.remove(zoneKey);
				return stats;
			}

			if (cacheEntry.triangleCount > (triangleBudget - stats.triangleCount))
			{
				return stats;
			}

			int sourceStart = cacheEntry.vertexStart;
			int sourceEnd = sourceStart + cacheEntry.vertexCount;
			if (sourceStart < 0 || sourceEnd < sourceStart || sourceEnd < 0
				|| sourceEnd > nativeStaticObjectZoneCacheVertexCount
				|| sourceEnd > nativeStaticObjectZoneCacheVertices.length)
			{
				nativeStaticObjectZoneCache.remove(zoneKey);
				dirtyZoneGeneration.put(zoneKey, sceneGeneration);
			}
			else
			{
				ensureNativeTerrainVertexCapacity(stats.cursor + cacheEntry.vertexCount);
				System.arraycopy(nativeStaticObjectZoneCacheVertices, sourceStart, nativeTerrainVertices, stats.cursor,
					cacheEntry.vertexCount);
				stats.cursor += cacheEntry.vertexCount;
				stats.triangleCount += cacheEntry.triangleCount;
				stats.texturedTriangleCount += cacheEntry.texturedTriangleCount;
				stats.modelCount += cacheEntry.modelCount;
				nativeStaticObjectZoneCacheReusedThisFrame++;
				dirtyZones.remove(zoneKey);
				dirtyZoneGeneration.remove(zoneKey);
				return stats;
			}
		}

		int zoneStartCursor = stats.cursor;
		int zoneStartTriangleCount = stats.triangleCount;
		int zoneStartModelCount = stats.modelCount;
		int zoneStartTexturedTriangleCount = stats.texturedTriangleCount;
		int zoneStartX = zoneX * NATIVE_SCENE_OBJECT_ZONE_SIZE;
		int zoneStartY = zoneY * NATIVE_SCENE_OBJECT_ZONE_SIZE;
		int zoneEndX = Math.min(maxX - 1, zoneStartX + NATIVE_SCENE_OBJECT_ZONE_SIZE - 1);
		int zoneEndY = Math.min(maxY - 1, zoneStartY + NATIVE_SCENE_OBJECT_ZONE_SIZE - 1);
		stats = appendStaticObjectZoneFromTileRange(stats, planeTiles,
			zoneStartX, zoneEndX, zoneStartY, zoneEndY,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			invViewportWidth, invViewportHeight,
			cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
			textureProvider, triangleBudget);

		int zoneTriangleCount = stats.triangleCount - zoneStartTriangleCount;
		int zoneTexturedTriangleCount = stats.texturedTriangleCount - zoneStartTexturedTriangleCount;
		int zoneModelCount = stats.modelCount - zoneStartModelCount;
		boolean zoneCompleted = stats.triangleCount < triangleBudget || zoneTriangleCount == 0;
		if (zoneCompleted)
		{
			int zoneVertexCount = stats.cursor - zoneStartCursor;
			int cacheVertexStart = nativeStaticObjectZoneCacheVertexCount;
			ensureNativeStaticObjectZoneCacheVertexCapacity(cacheVertexStart + zoneVertexCount);
			System.arraycopy(nativeTerrainVertices, zoneStartCursor, nativeStaticObjectZoneCacheVertices, cacheVertexStart,
				zoneVertexCount);
			nativeStaticObjectZoneCache.put(zoneKey, new NativeStaticObjectZoneCacheEntry(
				cacheVertexStart,
				zoneVertexCount,
				sceneGeneration,
				zoneTriangleCount,
				zoneTexturedTriangleCount,
				zoneModelCount));
			nativeStaticObjectZoneCacheVertexCount = cacheVertexStart + zoneVertexCount;
			nativeStaticObjectZoneCacheRebuiltThisFrame++;
			dirtyZones.remove(zoneKey);
			dirtyZoneGeneration.remove(zoneKey);
			fullRebuildFallbackUsedThisFrame = fullRebuildFallbackUsedThisFrame || forceFullRebuild;
		}
		else
		{
			stats.cursor = zoneStartCursor;
			stats.triangleCount = zoneStartTriangleCount;
			stats.texturedTriangleCount = zoneStartTexturedTriangleCount;
			stats.modelCount = zoneStartModelCount;
			dirtyZones.add(zoneKey);
			dirtyZoneGeneration.put(zoneKey, sceneGeneration);
		}

		return stats;
	}

	private StaticObjectBuildStats appendStaticObjectZoneFromTileRange(StaticObjectBuildStats stats, Tile[][] planeTiles,
		int minTileX, int maxTileX, int minTileY, int maxTileY,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float invViewportWidth, float invViewportHeight,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int triangleBudget)
	{
		for (int x = minTileX; x <= maxTileX && stats.triangleCount < triangleBudget; x++)
		{
			for (int y = minTileY; y <= maxTileY && stats.triangleCount < triangleBudget; y++)
			{
				stats = appendStaticObjectsFromSceneTile(stats, planeTiles, x, y,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					invViewportWidth, invViewportHeight,
					cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
					textureProvider, triangleBudget);
			}
		}

		return stats;
	}

	private static int makePackedZoneCoordinate(int zoneX, int zoneY)
	{
		return (zoneX & 0x7F) | ((zoneY & 0x7F) << 7);
	}

	private void logRoofVisibilityState()
	{
		if (!log.isInfoEnabled())
		{
			return;
		}

		long now = System.nanoTime();
		if (now < nextRoofVisibilityLogNanos)
		{
			return;
		}

		log.info("Roof visibility state: emittedRoofTriangles={} skippedRoofTriangles={} roofFallbackDisabled={}",
			emittedRoofTriangles,
			skippedRoofTriangles,
			roofFallbackDisabled);
		nextRoofVisibilityLogNanos = now + ROOF_VISIBILITY_LOG_THROTTLE_NS;
	}

	private boolean isRoofTileVisible(Set<Integer> visibleTiles, int tileX, int tileY)
	{
		if (visibleTiles == null)
		{
			return false;
		}

		int packedTile = makePackedRoofTileCoordinate(tileX, tileY);
		if (visibleTiles.contains(packedTile))
		{
			return true;
		}

		return visibleTiles.contains((tileX & 0xFF) | ((tileY & 0xFF) << 8));
	}

	private static int makePackedRoofTileCoordinate(int tileX, int tileY)
	{
		return (tileX & 0x7F) | ((tileY & 0x7F) << 7);
	}

	private StaticObjectBuildStats appendStaticObjectsFromSceneTile(StaticObjectBuildStats stats, Tile[][] planeTiles, int x, int y,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float invViewportWidth, float invViewportHeight,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int triangleBudget)
	{
		return appendStaticObjectsFromSceneTile(stats, planeTiles, x, y,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			invViewportWidth, invViewportHeight,
			cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
			textureProvider, triangleBudget, false);
	}

	private StaticObjectBuildStats appendStaticObjectsFromSceneTile(StaticObjectBuildStats stats, Tile[][] planeTiles, int x, int y,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float invViewportWidth, float invViewportHeight,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int triangleBudget, boolean countOnly)
	{
		if (stats.triangleCount >= triangleBudget || planeTiles == null
			|| x < 0 || x >= planeTiles.length)
		{
			return stats;
		}

		Tile[] row = planeTiles[x];
		if (row == null || y < 0 || y >= row.length)
		{
			return stats;
		}

		Tile tile = row[y];
		if (tile == null)
		{
			return stats;
		}

		stats = appendStaticObjectsFromTile(stats, tile,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			invViewportWidth, invViewportHeight,
			cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
			textureProvider, triangleBudget, countOnly);
		if (stats.triangleCount >= triangleBudget)
		{
			return stats;
		}

		Tile bridge = tile.getBridge();
		if (bridge != null)
		{
			stats = appendStaticObjectsFromTile(stats, bridge,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				invViewportWidth, invViewportHeight,
				cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
				textureProvider, triangleBudget, countOnly);
		}

		return stats;
	}

	private StaticObjectBuildStats appendStaticObjectsFromTile(StaticObjectBuildStats stats, Tile tile,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float invViewportWidth, float invViewportHeight,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int triangleBudget)
	{
		return appendStaticObjectsFromTile(stats, tile,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			invViewportWidth, invViewportHeight,
			cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
			textureProvider, triangleBudget, false);
	}

	private StaticObjectBuildStats appendStaticObjectsFromTile(StaticObjectBuildStats stats, Tile tile,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float invViewportWidth, float invViewportHeight,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int triangleBudget, boolean countOnly)
	{
		if (tile == null || stats.triangleCount >= triangleBudget)
		{
			return stats;
		}

		WallObject wallObject = tile.getWallObject();
		if (wallObject != null)
		{
			stats = appendStaticObjectRenderable(stats, wallObject.getRenderable1(),
				wallObject.getX(), wallObject.getY(), wallObject.getZ(), 0,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				invViewportWidth, invViewportHeight,
				cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
				textureProvider, triangleBudget, true, countOnly);
			if (stats.triangleCount >= triangleBudget)
			{
				return stats;
			}

			stats = appendStaticObjectRenderable(stats, wallObject.getRenderable2(),
				wallObject.getX(), wallObject.getY(), wallObject.getZ(), 0,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				invViewportWidth, invViewportHeight,
				cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
				textureProvider, triangleBudget, true, countOnly);
		}

		DecorativeObject decorativeObject = tile.getDecorativeObject();
		if (decorativeObject != null && stats.triangleCount < triangleBudget)
		{
			stats = appendStaticObjectRenderable(stats, decorativeObject.getRenderable(),
				decorativeObject.getX() + decorativeObject.getXOffset(),
				decorativeObject.getY() + decorativeObject.getYOffset(),
				decorativeObject.getZ(), 0,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				invViewportWidth, invViewportHeight,
				cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
				textureProvider, triangleBudget, true, countOnly);
			if (stats.triangleCount >= triangleBudget)
			{
				return stats;
			}

			stats = appendStaticObjectRenderable(stats, decorativeObject.getRenderable2(),
				decorativeObject.getX() + decorativeObject.getXOffset2(),
				decorativeObject.getY() + decorativeObject.getYOffset2(),
				decorativeObject.getZ(), 0,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				invViewportWidth, invViewportHeight,
				cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
				textureProvider, triangleBudget, true, countOnly);
		}

		GroundObject groundObject = tile.getGroundObject();
		if (groundObject != null && stats.triangleCount < triangleBudget)
		{
			stats = appendStaticObjectRenderable(stats, groundObject.getRenderable(),
				groundObject.getX(), groundObject.getY(), groundObject.getZ(), 0,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				invViewportWidth, invViewportHeight,
				cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
				textureProvider, triangleBudget, true, countOnly);
		}

		GameObject[] gameObjects = tile.getGameObjects();
		if (gameObjects != null && stats.triangleCount < triangleBudget)
		{
			Point tileSceneLocation = tile.getSceneLocation();
			for (int i = 0; i < gameObjects.length && stats.triangleCount < triangleBudget; i++)
			{
				GameObject gameObject = gameObjects[i];
				if (gameObject == null)
				{
					continue;
				}
				Point minLocation = gameObject.getSceneMinLocation();
				if (tileSceneLocation != null && minLocation != null && !minLocation.equals(tileSceneLocation))
				{
					continue;
				}

				stats = appendStaticObjectRenderable(stats, gameObject.getRenderable(),
					gameObject.getX(), gameObject.getY(), gameObject.getZ(), gameObject.getModelOrientation(),
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					invViewportWidth, invViewportHeight,
					cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
					textureProvider, triangleBudget, true, countOnly);
			}
		}

		return stats;
	}

	private StaticObjectBuildStats appendStaticObjectRenderable(StaticObjectBuildStats stats,
		Renderable renderable,
		int centerX, int centerY, int centerZ, int rotate,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float invViewportWidth, float invViewportHeight,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int triangleBudget, boolean allowAlphaCutoutTextures)
	{
		return appendStaticObjectRenderable(stats, renderable,
			centerX, centerY, centerZ, rotate,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			invViewportWidth, invViewportHeight,
			cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
			textureProvider, triangleBudget, allowAlphaCutoutTextures, false);
	}

	private StaticObjectBuildStats appendStaticObjectRenderable(StaticObjectBuildStats stats,
		Renderable renderable,
		int centerX, int centerY, int centerZ, int rotate,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		float invViewportWidth, float invViewportHeight,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		TextureProvider textureProvider, int triangleBudget, boolean allowAlphaCutoutTextures, boolean countOnly)
	{
		if (renderable == null || stats.triangleCount >= triangleBudget)
		{
			return stats;
		}

		Model model = resolveRenderableModel(renderable);
		if (model == null)
		{
			return stats;
		}

		int vertexCount = model.getVerticesCount();
		int faceCount = model.getFaceCount();
		if (vertexCount < 3 || faceCount <= 0)
		{
			return stats;
		}

		float[] verticesX = model.getVerticesX();
		float[] verticesY = model.getVerticesY();
		float[] verticesZ = model.getVerticesZ();
		int[] faceIndices1 = model.getFaceIndices1();
		int[] faceIndices2 = model.getFaceIndices2();
		int[] faceIndices3 = model.getFaceIndices3();
		int[] faceColors1 = model.getFaceColors1();
		int[] faceColors2 = model.getFaceColors2();
		int[] faceColors3 = model.getFaceColors3();
		short[] faceTextures = model.getFaceTextures();
		byte[] textureFaces = model.getTextureFaces();
		int[] texIndices1 = model.getTexIndices1();
		int[] texIndices2 = model.getTexIndices2();
		int[] texIndices3 = model.getTexIndices3();
		byte[] faceTransparencies = model.getFaceTransparencies();
		byte[] faceRenderPriorities = model.getFaceRenderPriorities();
		byte[] faceBiases = model.getFaceBias();
		byte overrideAmount = model.getOverrideAmount();
		byte overrideHue = model.getOverrideHue();
		byte overrideSaturation = model.getOverrideSaturation();
		byte overrideLuminance = model.getOverrideLuminance();
		if (verticesX == null || verticesY == null || verticesZ == null
			|| faceIndices1 == null || faceIndices2 == null || faceIndices3 == null)
		{
			return stats;
		}
		if (verticesX.length < vertexCount || verticesY.length < vertexCount || verticesZ.length < vertexCount)
		{
			return stats;
		}

		int safeFaceCount = Math.min(faceCount, Math.min(faceIndices1.length, Math.min(faceIndices2.length, faceIndices3.length)));
		if (safeFaceCount <= 0)
		{
			return stats;
		}

		int orientation = rotate & 2047;
		boolean hasOrientation = orientation != 0;
		int orientSin = hasOrientation ? Perspective.SINE[orientation] : 0;
		int orientCos = hasOrientation ? Perspective.COSINE[orientation] : 0;

		ensureNativeStaticObjectProjectionCapacity(vertexCount);

		// Match RuneLite model upload behavior for dynamic actors: keep all faces and
		// let shader/depth clipping handle visibility instead of pre-dropping vertices.
		boolean requireProjectedVertexValidity = allowAlphaCutoutTextures;
		if (requireProjectedVertexValidity)
		{
			Perspective.modelToCanvas(client, vertexCount, centerX, centerY, centerZ, orientation,
				verticesX, verticesZ, verticesY,
				nativeStaticObjectProjectedX, nativeStaticObjectProjectedY);
		}

		for (int i = 0; i < vertexCount; i++)
		{
			if (requireProjectedVertexValidity)
			{
				int projectedX = nativeStaticObjectProjectedX[i];
				int projectedY = nativeStaticObjectProjectedY[i];
				if (projectedX == Integer.MIN_VALUE || projectedY == Integer.MIN_VALUE)
				{
					nativeStaticObjectProjectedValid[i] = false;
					continue;
				}
			}

			int modelX = Math.round(verticesX[i]);
			int modelY = Math.round(verticesY[i]);
			int modelZ = Math.round(verticesZ[i]);
			if (hasOrientation)
			{
				int originalX = modelX;
				modelX = ((originalX * orientCos) + (modelZ * orientSin)) >> 16;
				modelZ = ((modelZ * orientCos) - (originalX * orientSin)) >> 16;
			}

				int localX = centerX + modelX;
				int localY = centerY + modelZ;
				int worldHeight = centerZ + modelY;
				nativeStaticObjectProjectedNdcX[i] = localX;
				nativeStaticObjectProjectedNdcY[i] = localY;
				nativeStaticObjectProjectedDepth[i] = worldHeight;
				nativeStaticObjectProjectedValid[i] = true;
			}

		int trianglesBeforeModel = stats.triangleCount;
		boolean relightingEnabled = isNativeLightingEnabled();
		int[] faceRenderOrder = null;
		int orderedFaceCount = safeFaceCount;
		if (!allowAlphaCutoutTextures)
		{
			int sortedFaceCount = buildVanillaDynamicFaceRenderOrder(
				model, safeFaceCount, vertexCount,
				faceIndices1, faceIndices2, faceIndices3,
				faceRenderPriorities,
				centerX, centerY, centerZ,
				cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch);
			if (sortedFaceCount > 0)
			{
				orderedFaceCount = sortedFaceCount;
				faceRenderOrder = nativeDynamicFaceOrder;
			}
		}

		for (int faceCursor = 0; faceCursor < orderedFaceCount && stats.triangleCount < triangleBudget; faceCursor++)
		{
			int face = faceRenderOrder != null ? faceRenderOrder[faceCursor] : faceCursor;
			int a = faceIndices1[face];
			int b = faceIndices2[face];
			int c = faceIndices3[face];
			if (a < 0 || b < 0 || c < 0 || a >= vertexCount || b >= vertexCount || c >= vertexCount)
			{
				continue;
			}
			if (!nativeStaticObjectProjectedValid[a] || !nativeStaticObjectProjectedValid[b] || !nativeStaticObjectProjectedValid[c])
			{
				continue;
			}

			float faceAlpha = 1f;
			if (faceTransparencies != null && face < faceTransparencies.length)
			{
				faceAlpha = clamp01(1f - ((faceTransparencies[face] & 0xFF) / 255f));
				if (faceAlpha <= 0.01f)
				{
					continue;
				}
			}

			float textureSlot = 0f;
			boolean texturedFace = false;
			if (faceTextures != null && face < faceTextures.length)
			{
				int textureId = faceTextures[face];
				if (textureId >= 0)
				{
					float resolvedSlot = resolveNativeTextureSlotById(textureId, textureProvider);
					if (resolvedSlot > 0f)
					{
						boolean alphaCutoutTexture = allowAlphaCutoutTextures
							&& isLikelyAlphaCutoutTexture(textureId, textureProvider);
						textureSlot = alphaCutoutTexture ? -resolvedSlot : resolvedSlot;
						texturedFace = true;
					}
				}
			}

				int colorHslA = (faceColors1 != null && face < faceColors1.length) ? faceColors1[face] : -1;
				int colorHslB = (faceColors2 != null && face < faceColors2.length) ? faceColors2[face] : -1;
				int colorHslC = (faceColors3 != null && face < faceColors3.length) ? faceColors3[face] : -1;
				if (colorHslC == -2)
				{
					continue;
				}
			if (colorHslC == -1)
			{
				colorHslB = colorHslA;
				colorHslC = colorHslA;
			}
			if (!texturedFace && overrideAmount > 0 && colorHslA >= 0 && colorHslB >= 0 && colorHslC >= 0)
			{
				colorHslA = interpolateModelFaceHsl(colorHslA, overrideHue, overrideSaturation, overrideLuminance, overrideAmount);
				colorHslB = interpolateModelFaceHsl(colorHslB, overrideHue, overrideSaturation, overrideLuminance, overrideAmount);
				colorHslC = interpolateModelFaceHsl(colorHslC, overrideHue, overrideSaturation, overrideLuminance, overrideAmount);
			}

				float lambert = computeStaticObjectFaceShade(verticesX, verticesY, verticesZ, a, b, c);
				float lightFactor = relightingEnabled
					? computeLightingFactorFromLambert(lambert)
					: clamp01(0.55f + (0.45f * lambert));
				float base = clamp01(0.32f + (0.46f * lightFactor));
				float colorAR = base * 0.98f;
				float colorAG = base * 0.92f;
				float colorAB = base * 0.78f;
				float colorBR = colorAR;
			float colorBG = colorAG;
			float colorBB = colorAB;
			float colorCR = colorAR;
			float colorCG = colorAG;
			float colorCB = colorAB;

				float shadeMultiplier = relightingEnabled ? lightFactor : 1f;
			boolean hasFaceColors = colorHslA >= 0 && colorHslB >= 0 && colorHslC >= 0;
			if (!texturedFace && hasFaceColors)
			{
				int rgbA = convertPackedHslToRgb(colorHslA);
				int rgbB = convertPackedHslToRgb(colorHslB);
				int rgbC = convertPackedHslToRgb(colorHslC);
				if (rgbA >= 0 && rgbB >= 0 && rgbC >= 0)
				{
					colorAR = clamp01((((rgbA >> 16) & 0xFF) / 255f) * shadeMultiplier);
					colorAG = clamp01((((rgbA >> 8) & 0xFF) / 255f) * shadeMultiplier);
					colorAB = clamp01(((rgbA & 0xFF) / 255f) * shadeMultiplier);
					colorBR = clamp01((((rgbB >> 16) & 0xFF) / 255f) * shadeMultiplier);
					colorBG = clamp01((((rgbB >> 8) & 0xFF) / 255f) * shadeMultiplier);
					colorBB = clamp01(((rgbB & 0xFF) / 255f) * shadeMultiplier);
					colorCR = clamp01((((rgbC >> 16) & 0xFF) / 255f) * shadeMultiplier);
					colorCG = clamp01((((rgbC >> 8) & 0xFF) / 255f) * shadeMultiplier);
					colorCB = clamp01(((rgbC & 0xFF) / 255f) * shadeMultiplier);
				}
			}
			else if (texturedFace)
			{
				// Mirror RuneLite frag textured path: light = (packedHsl & 0xFFFF) / 127.
				float lightA = clamp01((colorHslA & 0xFFFF) / 127f);
				float lightB = clamp01((colorHslB & 0xFFFF) / 127f);
				float lightC = clamp01((colorHslC & 0xFFFF) / 127f);
				lightA *= shadeMultiplier;
				lightB *= shadeMultiplier;
				lightC *= shadeMultiplier;
				colorAR = colorAG = colorAB = clamp01(lightA);
				colorBR = colorBG = colorBB = clamp01(lightB);
				colorCR = colorCG = colorCB = clamp01(lightC);
			}
			setFallbackTriangleUv(nativeStaticObjectFaceUvScratch);
			if (texturedFace)
			{
				boolean hasUv = computeModelFaceUv(
					verticesX, verticesY, verticesZ,
					faceIndices1, faceIndices2, faceIndices3,
					textureFaces, texIndices1, texIndices2, texIndices3,
					face, nativeStaticObjectFaceUvScratch);
				if (!hasUv)
				{
					// Keep fallback UVs so the face can still render instead of disappearing entirely.
				}
			}
			float depthBias = 0f;
			if (faceBiases != null && face < faceBiases.length)
			{
				depthBias = faceBiases[face] & 0xFF;
			}
			if (countOnly)
			{
				stats.triangleCount++;
				if (texturedFace)
				{
					stats.texturedTriangleCount++;
				}
				continue;
			}
			stats.cursor = appendNativeTerrainVertex(stats.cursor,
				nativeStaticObjectProjectedNdcX[a], nativeStaticObjectProjectedNdcY[a], nativeStaticObjectProjectedDepth[a],
				nativeStaticObjectFaceUvScratch[0], nativeStaticObjectFaceUvScratch[1], textureSlot, depthBias,
				colorAR, colorAG, colorAB, faceAlpha);
			stats.cursor = appendNativeTerrainVertex(stats.cursor,
				nativeStaticObjectProjectedNdcX[b], nativeStaticObjectProjectedNdcY[b], nativeStaticObjectProjectedDepth[b],
				nativeStaticObjectFaceUvScratch[2], nativeStaticObjectFaceUvScratch[3], textureSlot, depthBias,
				colorBR, colorBG, colorBB, faceAlpha);
			stats.cursor = appendNativeTerrainVertex(stats.cursor,
				nativeStaticObjectProjectedNdcX[c], nativeStaticObjectProjectedNdcY[c], nativeStaticObjectProjectedDepth[c],
				nativeStaticObjectFaceUvScratch[4], nativeStaticObjectFaceUvScratch[5], textureSlot, depthBias,
				colorCR, colorCG, colorCB, faceAlpha);
			stats.triangleCount++;
			if (texturedFace)
			{
				stats.texturedTriangleCount++;
			}
		}

		if (stats.triangleCount > trianglesBeforeModel)
		{
			stats.modelCount++;
		}

		return stats;
	}

	private DynamicEntityBuildStats appendNativeDynamicEntityMeshes(int plane, TextureProvider textureProvider,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		int focusSceneX, int focusSceneY, int cullRadius,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		int cursor, int triangleBudget, boolean includeSortedNoDepth)
	{
		DynamicEntityBuildStats stats = new DynamicEntityBuildStats(cursor);
		if (!isNativeDynamicEntitiesEnabled()
			|| triangleBudget <= 0
			|| viewportWidth < 1
			|| viewportHeight < 1)
		{
			return stats;
		}

		boolean includePlayers = isNativePlayerEntitiesEnabled();
		boolean includeNpcs = isNativeNpcEntitiesEnabled();
		if (!includePlayers && !includeNpcs)
		{
			return stats;
		}

		if (includePlayers)
		{
			Player localPlayer = client.getLocalPlayer();
			if (localPlayer != null)
			{
				stats = appendNativeDynamicActor(stats, localPlayer, plane, true, textureProvider,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					focusSceneX, focusSceneY, cullRadius,
					cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
					triangleBudget, includeSortedNoDepth);
			}

			for (Player player : client.getPlayers())
			{
				if (stats.triangleCount >= triangleBudget)
				{
					break;
				}
				if (player == null || player == localPlayer)
				{
					continue;
				}

				stats = appendNativeDynamicActor(stats, player, plane, true, textureProvider,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					focusSceneX, focusSceneY, cullRadius,
					cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
					triangleBudget, includeSortedNoDepth);
			}
		}

		if (includeNpcs)
		{
			for (NPC npc : client.getNpcs())
			{
				if (stats.triangleCount >= triangleBudget)
				{
					break;
				}
				if (npc == null)
				{
					continue;
				}

				stats = appendNativeDynamicActor(stats, npc, plane, false, textureProvider,
					viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
					focusSceneX, focusSceneY, cullRadius,
					cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
					triangleBudget, includeSortedNoDepth);
			}
		}

		if (stats.triangleCount >= triangleBudget && !loggedNativeDynamicEntityCapNotice)
		{
			loggedNativeDynamicEntityCapNotice = true;
			log.warn("Native dynamic entity triangle cap reached ({}); skipping remaining entities this frame",
				triangleBudget);
		}

		return stats;
	}

	private DynamicEntityBuildStats appendNativeDynamicActor(DynamicEntityBuildStats stats,
		Actor actor, int plane, boolean playerEntity, TextureProvider textureProvider,
		int viewportWidth, int viewportHeight, int viewportXOffset, int viewportYOffset,
		int focusSceneX, int focusSceneY, int cullRadius,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch,
		int triangleBudget, boolean includeSortedNoDepth)
	{
		if (actor == null || stats.triangleCount >= triangleBudget)
		{
			return stats;
		}

		boolean sortedNoDepth = actor.getRenderMode() == Renderable.RENDERMODE_SORTED_NO_DEPTH;
		if (sortedNoDepth != includeSortedNoDepth)
		{
			return stats;
		}

		LocalPoint location = actor.getLocalLocation();
		if (location == null)
		{
			return stats;
		}

		net.runelite.api.coords.WorldPoint worldLocation = actor.getWorldLocation();
		if (worldLocation != null && worldLocation.getPlane() != plane)
		{
			return stats;
		}

		int sceneX = location.getSceneX();
		int sceneY = location.getSceneY();
		if (Math.abs(sceneX - focusSceneX) > cullRadius || Math.abs(sceneY - focusSceneY) > cullRadius)
		{
			return stats;
		}

		int centerX = location.getX();
		int centerY = location.getY();
		int centerZ = Perspective.getTileHeight(client, location, plane) - actor.getAnimationHeightOffset();
		int orientation = actor.getCurrentOrientation();
		if (orientation < 0 || orientation >= 2048)
		{
			orientation = actor.getOrientation();
		}

		StaticObjectBuildStats meshStats = new StaticObjectBuildStats(stats.cursor);
		meshStats.triangleCount = stats.triangleCount;
		meshStats.texturedTriangleCount = stats.texturedTriangleCount;
		meshStats.modelCount = stats.modelCount;
		meshStats = appendStaticObjectRenderable(meshStats, actor,
			centerX, centerY, centerZ, orientation,
			viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
			1f / Math.max(1, viewportWidth), 1f / Math.max(1, viewportHeight),
			cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch,
			textureProvider, triangleBudget, false);

		if (meshStats.triangleCount > stats.triangleCount)
		{
			if (playerEntity)
			{
				stats.playerEntityCount++;
			}
			else
			{
				stats.npcEntityCount++;
			}
		}

		stats.cursor = meshStats.cursor;
		stats.triangleCount = meshStats.triangleCount;
		stats.texturedTriangleCount = meshStats.texturedTriangleCount;
		stats.modelCount = meshStats.modelCount;
		return stats;
	}

	private static Model resolveRenderableModel(Renderable renderable)
	{
		if (renderable == null)
		{
			return null;
		}

		if (renderable instanceof Model)
		{
			return (Model) renderable;
		}

		if (renderable instanceof DynamicObject)
		{
			return ((DynamicObject) renderable).getModelZbuf();
		}

		return renderable.getModel();
	}

	private int buildVanillaDynamicFaceRenderOrder(
		Model model,
		int safeFaceCount, int vertexCount,
		int[] faceIndices1, int[] faceIndices2, int[] faceIndices3,
		byte[] faceRenderPriorities,
		int centerX, int centerY, int centerZ,
		float cameraX, float cameraY, float cameraZ, float sinYaw, float cosYaw, float sinPitch, float cosPitch)
	{
		if (model == null || safeFaceCount <= 0 || vertexCount < 3
			|| faceIndices1 == null || faceIndices2 == null || faceIndices3 == null)
		{
			return 0;
		}

		ensureNativeDynamicSortCapacity(vertexCount, safeFaceCount);

		float baseDx = centerX - cameraX;
		float baseDy = centerY - cameraY;
		float baseDz = centerZ - cameraZ;
		float baseYYaw = (baseDy * cosYaw) - (baseDx * sinYaw);
		float zeroDepthF = (baseYYaw * cosPitch) + (baseDz * sinPitch);
		int zeroDepth = Float.isFinite(zeroDepthF) ? (int) zeroDepthF : 0;

		int validVertices = 0;
		for (int i = 0; i < vertexCount; i++)
		{
			if (!nativeStaticObjectProjectedValid[i])
			{
				nativeDynamicVertexDepth[i] = Integer.MIN_VALUE;
				continue;
			}

			float dx = nativeStaticObjectProjectedNdcX[i] - cameraX;
			float dy = nativeStaticObjectProjectedNdcY[i] - cameraY;
			float dz = nativeStaticObjectProjectedDepth[i] - cameraZ;
			float xYaw = (dx * cosYaw) + (dy * sinYaw);
			float yYaw = (dy * cosYaw) - (dx * sinYaw);
			float zPitch = (dz * cosPitch) - (yYaw * sinPitch);
			float cameraDepth = (yYaw * cosPitch) + (dz * sinPitch);
			if (!Float.isFinite(xYaw) || !Float.isFinite(zPitch) || !Float.isFinite(cameraDepth)
				|| cameraDepth <= NATIVE_SCENE_PROJECTION_NEAR_CLIP)
			{
				nativeDynamicVertexDepth[i] = Integer.MIN_VALUE;
				continue;
			}

			nativeDynamicProjectedScreenX[i] = xYaw / cameraDepth;
			nativeDynamicProjectedScreenY[i] = zPitch / cameraDepth;
			nativeDynamicVertexDepth[i] = (int) cameraDepth - zeroDepth;
			validVertices++;
		}

		if (validVertices < 3)
		{
			return 0;
		}

		int diameter = model.getDiameter();
		int radius = model.getRadius();
		if (diameter <= 0 || diameter > 6000)
		{
			return 0;
		}

		int[] zSortHead = new int[diameter];
		int[] zSortTail = new int[diameter];
		Arrays.fill(zSortHead, -1);
		Arrays.fill(zSortTail, -1);
		Arrays.fill(nativeDynamicFaceNext, 0, safeFaceCount, -1);

		int minFz = diameter;
		int maxFz = -1;
		for (int face = 0; face < safeFaceCount; face++)
		{
			int a = faceIndices1[face];
			int b = faceIndices2[face];
			int c = faceIndices3[face];
			if (a < 0 || b < 0 || c < 0 || a >= vertexCount || b >= vertexCount || c >= vertexCount)
			{
				continue;
			}

			int depthA = nativeDynamicVertexDepth[a];
			int depthB = nativeDynamicVertexDepth[b];
			int depthC = nativeDynamicVertexDepth[c];
			if (depthA == Integer.MIN_VALUE || depthB == Integer.MIN_VALUE || depthC == Integer.MIN_VALUE)
			{
				continue;
			}

			float ax = nativeDynamicProjectedScreenX[a];
			float ay = nativeDynamicProjectedScreenY[a];
			float bx = nativeDynamicProjectedScreenX[b];
			float by = nativeDynamicProjectedScreenY[b];
			float cx = nativeDynamicProjectedScreenX[c];
			float cy = nativeDynamicProjectedScreenY[c];
			if (((ax - bx) * (cy - by)) - ((cx - bx) * (ay - by)) <= 0f)
			{
				continue;
			}

			int distance = radius + ((depthA + depthB + depthC) / 3);
			if (distance < 0 || distance >= diameter)
			{
				continue;
			}

			int tail = zSortTail[distance];
			if (tail == -1)
			{
				zSortHead[distance] = face;
				zSortTail[distance] = face;
			}
			else
			{
				nativeDynamicFaceNext[tail] = face;
				zSortTail[distance] = face;
			}

			minFz = Math.min(minFz, distance);
			maxFz = Math.max(maxFz, distance);
		}

		if (maxFz < minFz)
		{
			return 0;
		}

		int orderCursor = 0;
		if (faceRenderPriorities == null || faceRenderPriorities.length < safeFaceCount)
		{
			for (int distance = maxFz; distance >= minFz; distance--)
			{
				for (int face = zSortHead[distance]; face != -1; face = nativeDynamicFaceNext[face])
				{
					nativeDynamicFaceOrder[orderCursor++] = face;
				}
			}
			return orderCursor;
		}

		int[] priorityCounts = new int[12];
		int[] priorityDistanceSums = new int[12];
		int[][] orderedFacesByPriority = new int[12][];
		for (int priority = 0; priority < 12; priority++)
		{
			orderedFacesByPriority[priority] = new int[safeFaceCount];
		}

		for (int distance = maxFz; distance >= minFz; distance--)
		{
			for (int face = zSortHead[distance]; face != -1; face = nativeDynamicFaceNext[face])
			{
				int priority = faceRenderPriorities[face] & 0xFF;
				if (priority < 0 || priority > 11)
				{
					priority = 11;
				}
				int distIdx = priorityCounts[priority]++;
				orderedFacesByPriority[priority][distIdx] = face;
				if (priority < 10)
				{
					priorityDistanceSums[priority] += distance;
				}
				else if (priority == 10)
				{
					nativeDynamicFaceDistance10[distIdx] = distance;
				}
				else
				{
					nativeDynamicFaceDistance11[distIdx] = distance;
				}
			}
		}

		int avg12 = 0;
		if (priorityCounts[1] > 0 || priorityCounts[2] > 0)
		{
			avg12 = (priorityDistanceSums[1] + priorityDistanceSums[2]) / (priorityCounts[1] + priorityCounts[2]);
		}
		int avg34 = 0;
		if (priorityCounts[3] > 0 || priorityCounts[4] > 0)
		{
			avg34 = (priorityDistanceSums[3] + priorityDistanceSums[4]) / (priorityCounts[3] + priorityCounts[4]);
		}
		int avg68 = 0;
		if (priorityCounts[6] > 0 || priorityCounts[8] > 0)
		{
			avg68 = (priorityDistanceSums[6] + priorityDistanceSums[8]) / (priorityCounts[6] + priorityCounts[8]);
		}

		int drawnFaces = 0;
		int numDynamicFaces = priorityCounts[10];
		int[] dynamicFaces = orderedFacesByPriority[10];
		int[] dynamicFaceDistances = nativeDynamicFaceDistance10;
		if (drawnFaces == numDynamicFaces)
		{
			drawnFaces = 0;
			numDynamicFaces = priorityCounts[11];
			dynamicFaces = orderedFacesByPriority[11];
			dynamicFaceDistances = nativeDynamicFaceDistance11;
		}

		int currentDynamicDistance = drawnFaces < numDynamicFaces ? dynamicFaceDistances[drawnFaces] : -1000;
		for (int priority = 0; priority < 10; priority++)
		{
			while (priority == 0 && currentDynamicDistance > avg12)
			{
				nativeDynamicFaceOrder[orderCursor++] = dynamicFaces[drawnFaces++];
				if (drawnFaces == numDynamicFaces && dynamicFaces != orderedFacesByPriority[11])
				{
					drawnFaces = 0;
					numDynamicFaces = priorityCounts[11];
					dynamicFaces = orderedFacesByPriority[11];
					dynamicFaceDistances = nativeDynamicFaceDistance11;
				}
				currentDynamicDistance = drawnFaces < numDynamicFaces ? dynamicFaceDistances[drawnFaces] : -1000;
			}

			while (priority == 3 && currentDynamicDistance > avg34)
			{
				nativeDynamicFaceOrder[orderCursor++] = dynamicFaces[drawnFaces++];
				if (drawnFaces == numDynamicFaces && dynamicFaces != orderedFacesByPriority[11])
				{
					drawnFaces = 0;
					numDynamicFaces = priorityCounts[11];
					dynamicFaces = orderedFacesByPriority[11];
					dynamicFaceDistances = nativeDynamicFaceDistance11;
				}
				currentDynamicDistance = drawnFaces < numDynamicFaces ? dynamicFaceDistances[drawnFaces] : -1000;
			}

			while (priority == 5 && currentDynamicDistance > avg68)
			{
				nativeDynamicFaceOrder[orderCursor++] = dynamicFaces[drawnFaces++];
				if (drawnFaces == numDynamicFaces && dynamicFaces != orderedFacesByPriority[11])
				{
					drawnFaces = 0;
					numDynamicFaces = priorityCounts[11];
					dynamicFaces = orderedFacesByPriority[11];
					dynamicFaceDistances = nativeDynamicFaceDistance11;
				}
				currentDynamicDistance = drawnFaces < numDynamicFaces ? dynamicFaceDistances[drawnFaces] : -1000;
			}

			int priorityCount = priorityCounts[priority];
			int[] priorityFaces = orderedFacesByPriority[priority];
			for (int i = 0; i < priorityCount; i++)
			{
				nativeDynamicFaceOrder[orderCursor++] = priorityFaces[i];
			}
		}

		while (currentDynamicDistance != -1000)
		{
			nativeDynamicFaceOrder[orderCursor++] = dynamicFaces[drawnFaces++];
			if (drawnFaces == numDynamicFaces && dynamicFaces != orderedFacesByPriority[11])
			{
				drawnFaces = 0;
				dynamicFaces = orderedFacesByPriority[11];
				numDynamicFaces = priorityCounts[11];
				dynamicFaceDistances = nativeDynamicFaceDistance11;
			}
			currentDynamicDistance = drawnFaces < numDynamicFaces ? dynamicFaceDistances[drawnFaces] : -1000;
		}

		return orderCursor;
	}

	private void ensureNativeDynamicSortCapacity(int minimumVertices, int minimumFaces)
	{
		if (nativeDynamicProjectedScreenX.length < minimumVertices)
		{
			nativeDynamicProjectedScreenX = new float[minimumVertices];
			nativeDynamicProjectedScreenY = new float[minimumVertices];
			nativeDynamicVertexDepth = new int[minimumVertices];
		}

		if (nativeDynamicFaceOrder.length < minimumFaces)
		{
			nativeDynamicFaceOrder = new int[minimumFaces];
			nativeDynamicFaceNext = new int[minimumFaces];
			nativeDynamicFaceDistance10 = new int[minimumFaces];
			nativeDynamicFaceDistance11 = new int[minimumFaces];
		}
	}

	private void ensureNativeStaticObjectProjectionCapacity(int minimumVertices)
	{
		if (nativeStaticObjectProjectedX.length >= minimumVertices)
		{
			return;
		}

		nativeStaticObjectProjectedX = new int[minimumVertices];
		nativeStaticObjectProjectedY = new int[minimumVertices];
		nativeStaticObjectProjectedNdcX = new float[minimumVertices];
		nativeStaticObjectProjectedNdcY = new float[minimumVertices];
		nativeStaticObjectProjectedDepth = new float[minimumVertices];
		nativeStaticObjectProjectedValid = new boolean[minimumVertices];
	}

	private static float computeStaticObjectFaceShade(float[] verticesX, float[] verticesY, float[] verticesZ,
		int a, int b, int c)
	{
		float ax = verticesX[a];
		float ay = verticesY[a];
		float az = verticesZ[a];
		float bx = verticesX[b];
		float by = verticesY[b];
		float bz = verticesZ[b];
		float cx = verticesX[c];
		float cy = verticesY[c];
		float cz = verticesZ[c];

		return computeLambertFromTriangle(ax, ay, az, bx, by, bz, cx, cy, cz);
	}

	private static int interpolateModelFaceHsl(int hsl, byte hue2, byte sat2, byte lum2, byte lerp)
	{
		int hue = (hsl >> 10) & 63;
		int sat = (hsl >> 7) & 7;
		int lum = hsl & 127;
		int amount = lerp & 255;
		if (hue2 != -1)
		{
			hue += (amount * (hue2 - hue)) >> 7;
		}
		if (sat2 != -1)
		{
			sat += (amount * (sat2 - sat)) >> 7;
		}
		if (lum2 != -1)
		{
			lum += (amount * (lum2 - lum)) >> 7;
		}
		hue = clampInt(hue, 0, 63);
		sat = clampInt(sat, 0, 7);
		lum = clampInt(lum, 0, 127);
		return (hue << 10) | (sat << 7) | lum;
	}

	private static final double VANILLA_HSL_BRIGHTNESS = 0.8d;
	private static final int[] VANILLA_HSL_TO_RGB = buildVanillaHslToRgbPalette(VANILLA_HSL_BRIGHTNESS);

	private static int[] buildVanillaHslToRgbPalette(double brightness)
	{
		int[] palette = new int[65536];
		for (int encodedHueSat = 0; encodedHueSat < 512; encodedHueSat++)
		{
			double hue = ((double) (encodedHueSat >> 3) / 64.0d) + 0.0078125d;
			double saturation = ((double) (encodedHueSat & 7) / 8.0d) + 0.0625d;
			for (int lightness = 0; lightness < 128; lightness++)
			{
				double luminance = (double) lightness / 128.0d;
				double r = luminance;
				double g = luminance;
				double b = luminance;
				if (saturation > 0.0d)
				{
					double q = luminance < 0.5d
						? (luminance * (1.0d + saturation))
						: ((luminance + saturation) - (luminance * saturation));
					double p = (2.0d * luminance) - q;
					r = hueToRgbComponent((float) p, (float) q, (float) (hue + (1.0d / 3.0d)));
					g = hueToRgbComponent((float) p, (float) q, (float) hue);
					b = hueToRgbComponent((float) p, (float) q, (float) (hue - (1.0d / 3.0d)));
				}

				int ri = clampInt((int) (r * 256.0d), 0, 255);
				int gi = clampInt((int) (g * 256.0d), 0, 255);
				int bi = clampInt((int) (b * 256.0d), 0, 255);
				int rgb = (ri << 16) | (gi << 8) | bi;
				rgb = applyVanillaBrightness(rgb, brightness);
				if ((rgb & 0x00FFFFFF) == 0)
				{
					rgb = 1;
				}
				palette[(encodedHueSat << 7) | lightness] = rgb & 0x00FFFFFF;
			}
		}
		return palette;
	}

	private static int applyVanillaBrightness(int rgb, double brightness)
	{
		double r = Math.pow(((rgb >> 16) & 0xFF) / 256.0d, brightness);
		double g = Math.pow(((rgb >> 8) & 0xFF) / 256.0d, brightness);
		double b = Math.pow((rgb & 0xFF) / 256.0d, brightness);
		int ri = clampInt((int) (r * 256.0d), 0, 255);
		int gi = clampInt((int) (g * 256.0d), 0, 255);
		int bi = clampInt((int) (b * 256.0d), 0, 255);
		return (ri << 16) | (gi << 8) | bi;
	}

	private static int convertPackedHslToRgb(int hsl)
	{
		if (hsl < 0)
		{
			return -1;
		}

		return VANILLA_HSL_TO_RGB[hsl & 0xFFFF];
	}

	private static float hueToRgbComponent(float p, float q, float t)
	{
		if (t < 0f)
		{
			t += 1f;
		}
		if (t > 1f)
		{
			t -= 1f;
		}
		if (t < (1f / 6f))
		{
			return p + ((q - p) * 6f * t);
		}
		if (t < 0.5f)
		{
			return q;
		}
		if (t < (2f / 3f))
		{
			return p + ((q - p) * ((2f / 3f) - t) * 6f);
		}
		return p;
	}

		private static void setFallbackTriangleUv(float[] outUv)
	{
		if (outUv == null || outUv.length < 6)
		{
			return;
		}

		outUv[0] = 0f;
		outUv[1] = 0f;
		outUv[2] = 1f;
		outUv[3] = 0f;
		outUv[4] = 0f;
		outUv[5] = 1f;
	}

	private static boolean computeModelFaceUv(
		float[] vertexX, float[] vertexY, float[] vertexZ,
		int[] faceIndices1, int[] faceIndices2, int[] faceIndices3,
		byte[] textureFaces, int[] texIndices1, int[] texIndices2, int[] texIndices3,
		int face, float[] outUv)
	{
		if (outUv == null || outUv.length < 6)
		{
			return false;
		}

		setFallbackTriangleUv(outUv);
		if (vertexX == null || vertexY == null || vertexZ == null
			|| faceIndices1 == null || faceIndices2 == null || faceIndices3 == null
			|| face < 0 || face >= faceIndices1.length || face >= faceIndices2.length || face >= faceIndices3.length)
		{
			return false;
		}

		if (textureFaces == null || texIndices1 == null || texIndices2 == null || texIndices3 == null
			|| face >= textureFaces.length || textureFaces[face] == -1)
		{
			// RuneLite fallback when no texture face is present.
			outUv[0] = 0f;
			outUv[1] = 0f;
			outUv[2] = 1f;
			outUv[3] = 0f;
			outUv[4] = 0f;
			outUv[5] = 1f;
			return true;
		}

		int triangleA = faceIndices1[face];
		int triangleB = faceIndices2[face];
		int triangleC = faceIndices3[face];
		if (triangleA < 0 || triangleB < 0 || triangleC < 0
			|| triangleA >= vertexX.length || triangleB >= vertexX.length || triangleC >= vertexX.length)
		{
			return true;
		}

		int textureFaceIndex = textureFaces[face] & 0xFF;
		if (textureFaceIndex >= texIndices1.length || textureFaceIndex >= texIndices2.length || textureFaceIndex >= texIndices3.length)
		{
			return true;
		}

		int texA = texIndices1[textureFaceIndex];
		int texB = texIndices2[textureFaceIndex];
		int texC = texIndices3[textureFaceIndex];
		if (texA < 0 || texB < 0 || texC < 0
			|| texA >= vertexX.length || texB >= vertexX.length || texC >= vertexX.length)
		{
			return true;
		}

		float v1x = vertexX[texA];
		float v1y = vertexY[texA];
		float v1z = vertexZ[texA];
		float v2x = vertexX[texB] - v1x;
		float v2y = vertexY[texB] - v1y;
		float v2z = vertexZ[texB] - v1z;
		float v3x = vertexX[texC] - v1x;
		float v3y = vertexY[texC] - v1y;
		float v3z = vertexZ[texC] - v1z;
		float v4x = vertexX[triangleA] - v1x;
		float v4y = vertexY[triangleA] - v1y;
		float v4z = vertexZ[triangleA] - v1z;
		float v5x = vertexX[triangleB] - v1x;
		float v5y = vertexY[triangleB] - v1y;
		float v5z = vertexZ[triangleB] - v1z;
		float v6x = vertexX[triangleC] - v1x;
		float v6y = vertexY[triangleC] - v1y;
		float v6z = vertexZ[triangleC] - v1z;

		float v7x = v2y * v3z - v2z * v3y;
		float v7y = v2z * v3x - v2x * v3z;
		float v7z = v2x * v3y - v2y * v3x;

		float v8x = v3y * v7z - v3z * v7y;
		float v8y = v3z * v7x - v3x * v7z;
		float v8z = v3x * v7y - v3y * v7x;

		float f = 1.0F / (v8x * v2x + v8y * v2y + v8z * v2z);
		float u0 = (v8x * v4x + v8y * v4y + v8z * v4z) * f;
		float u1 = (v8x * v5x + v8y * v5y + v8z * v5z) * f;
		float u2 = (v8x * v6x + v8y * v6y + v8z * v6z) * f;

		v8x = v2y * v7z - v2z * v7y;
		v8y = v2z * v7x - v2x * v7z;
		v8z = v2x * v7y - v2y * v7x;

		f = 1.0F / (v8x * v3x + v8y * v3y + v8z * v3z);
		float vv0 = (v8x * v4x + v8y * v4y + v8z * v4z) * f;
		float vv1 = (v8x * v5x + v8y * v5y + v8z * v5z) * f;
		float vv2 = (v8x * v6x + v8y * v6y + v8z * v6z) * f;

		if (!Float.isFinite(u0) || !Float.isFinite(vv0)
			|| !Float.isFinite(u1) || !Float.isFinite(vv1)
			|| !Float.isFinite(u2) || !Float.isFinite(vv2))
		{
			return true;
		}

		outUv[0] = u0;
		outUv[1] = vv0;
		outUv[2] = u1;
		outUv[3] = vv1;
		outUv[4] = u2;
		outUv[5] = vv2;
		return true;
	}

	private static final class NativeStaticObjectZoneCacheEntry
	{
		private final int vertexStart;
		private final int vertexCount;
		private final int buildGeneration;
		private final int triangleCount;
		private final int texturedTriangleCount;
		private final int modelCount;

		private NativeStaticObjectZoneCacheEntry(int vertexStart, int vertexCount, int buildGeneration,
			int triangleCount, int texturedTriangleCount, int modelCount)
		{
			this.vertexStart = vertexStart;
			this.vertexCount = vertexCount;
			this.buildGeneration = buildGeneration;
			this.triangleCount = triangleCount;
			this.texturedTriangleCount = texturedTriangleCount;
			this.modelCount = modelCount;
		}
	}

	private static final class StaticObjectBuildStats
		{
			private int cursor;
			private int triangleCount;
			private int texturedTriangleCount;
			private int modelCount;

		private StaticObjectBuildStats(int cursor)
		{
			this.cursor = cursor;
		}
	}

	private static final class DynamicEntityBuildStats
	{
		private int cursor;
		private int triangleCount;
		private int texturedTriangleCount;
		private int modelCount;
		private int playerEntityCount;
		private int npcEntityCount;

		private DynamicEntityBuildStats(int cursor)
		{
			this.cursor = cursor;
		}
	}

	private static final class TerrainModelBuildStats
	{
		private int cursor;
		private int triangleCount;
		private int texturedTriangleCount;

		private TerrainModelBuildStats(int cursor)
		{
			this.cursor = cursor;
		}
	}

	private void ensureNativeTerrainVertexCapacity(int minimumFloats)
	{
		if (nativeTerrainVertices.length >= minimumFloats)
		{
			return;
		}

		int newCapacity = Math.max(minimumFloats, Math.max(4096, nativeTerrainVertices.length * 2));
		nativeTerrainVertices = new float[newCapacity];
	}

	private void ensureNativeStaticObjectZoneCacheVertexCapacity(int minimumFloats)
	{
		if (nativeStaticObjectZoneCacheVertices.length >= minimumFloats)
		{
			return;
		}

		int newCapacity = Math.max(minimumFloats, Math.max(4096, nativeStaticObjectZoneCacheVertices.length * 2));
		nativeStaticObjectZoneCacheVertices = Arrays.copyOf(nativeStaticObjectZoneCacheVertices, newCapacity);
	}

	private void ensureNativeTerrainColorCapacity(int minimumPoints)
	{
		if (nativeTerrainColorR.length >= minimumPoints)
		{
			return;
		}

		nativeTerrainColorR = new float[minimumPoints];
		nativeTerrainColorG = new float[minimumPoints];
		nativeTerrainColorB = new float[minimumPoints];
	}

	private void ensureNativeTerrainProjectionCapacity(int minimumPoints)
	{
		if (nativeTerrainProjectedX.length >= minimumPoints)
		{
			return;
		}

		nativeTerrainProjectedX = new float[minimumPoints];
		nativeTerrainProjectedY = new float[minimumPoints];
		nativeTerrainProjectedDepth = new float[minimumPoints];
		nativeTerrainProjectedValid = new boolean[minimumPoints];
	}

	private void populateNativeTerrainColors(int[][] planeHeights, int sceneWidth, int sceneHeight, int minHeight,
		int heightRange, int gridWidth)
	{
		final float lightX = -0.45f;
		final float lightY = 0.78f;
		final float lightZ = -0.43f;

		for (int y = 0; y <= sceneHeight; y++)
		{
			for (int x = 0; x <= sceneWidth; x++)
			{
				int index = (y * gridWidth) + x;
				int h = planeHeights[x][y];
				float normalizedHeight = clamp01((h - minHeight) / (float) heightRange);

				int hx0 = sampleTerrainHeight(planeHeights, x - 1, y);
				int hx1 = sampleTerrainHeight(planeHeights, x + 1, y);
				int hy0 = sampleTerrainHeight(planeHeights, x, y - 1);
				int hy1 = sampleTerrainHeight(planeHeights, x, y + 1);
				float gradX = (hx1 - hx0) / 256f;
				float gradY = (hy1 - hy0) / 256f;

				float nx = -gradX;
				float ny = 1f;
				float nz = -gradY;
				float nLenInv = (float) (1.0 / Math.sqrt((nx * nx) + (ny * ny) + (nz * nz)));
				nx *= nLenInv;
				ny *= nLenInv;
				nz *= nLenInv;

				float lambert = clamp01((nx * lightX) + (ny * lightY) + (nz * lightZ));
				float light = clamp01(0.45f + (0.75f * lambert));
				float slope = Math.abs(gradX) + Math.abs(gradY);
				float slopeDarken = clamp01(1f - Math.min(0.35f, slope * 0.08f));

				// RS-inspired terrain palette: grass lowlands -> dirt midlands -> stone highlands.
				final float lowR = 0.24f, lowG = 0.34f, lowB = 0.16f;
				final float midR = 0.37f, midG = 0.30f, midB = 0.20f;
				final float highR = 0.55f, highG = 0.52f, highB = 0.46f;

					float baseR;
					float baseG;
					float baseB;
				if (normalizedHeight < 0.55f)
				{
					float t = clamp01(normalizedHeight / 0.55f);
					baseR = lerp(lowR, midR, t);
					baseG = lerp(lowG, midG, t);
					baseB = lerp(lowB, midB, t);
				}
				else
				{
					float t = clamp01((normalizedHeight - 0.55f) / 0.45f);
					baseR = lerp(midR, highR, t);
					baseG = lerp(midG, highG, t);
					baseB = lerp(midB, highB, t);
				}

					nativeTerrainColorR[index] = clamp01(baseR * light * slopeDarken);
					nativeTerrainColorG[index] = clamp01(baseG * light * slopeDarken);
					nativeTerrainColorB[index] = clamp01(baseB * light * slopeDarken);
					nativeTerrainProjectedDepth[index] = clamp01(1f - (normalizedHeight * 0.85f));
				}
			}
		}

	private static int sampleTerrainHeight(int[][] planeHeights, int x, int y)
	{
		int clampedX = clampInt(x, 0, planeHeights.length - 1);
		int clampedY = clampInt(y, 0, planeHeights[clampedX].length - 1);
		return planeHeights[clampedX][clampedY];
	}

	private static float lerp(float a, float b, float t)
	{
		return a + ((b - a) * t);
	}

	private float[] buildNativeSceneCameraParams(CanvasMetrics metrics)
	{
		int viewportWidth = client.getViewportWidth();
		int viewportHeight = client.getViewportHeight();
		if (viewportWidth < 1 || viewportHeight < 1)
		{
			viewportWidth = Math.max(1, metrics.widthPixels);
			viewportHeight = Math.max(1, metrics.heightPixels);
		}

		DepthCameraState depthCamera = captureDepthCameraState();
		float scale = client.getScale();
		if (!Float.isFinite(scale) || scale <= 0f)
		{
			scale = 512f;
		}

		nativeSceneCameraParams[0] = depthCamera.cameraX;
		nativeSceneCameraParams[1] = depthCamera.cameraY;
		nativeSceneCameraParams[2] = depthCamera.cameraZ;
		nativeSceneCameraParams[3] = scale;
		nativeSceneCameraParams[4] = depthCamera.sinYaw;
		nativeSceneCameraParams[5] = depthCamera.cosYaw;
		nativeSceneCameraParams[6] = depthCamera.sinPitch;
		nativeSceneCameraParams[7] = depthCamera.cosPitch;
		nativeSceneCameraParams[8] = viewportWidth;
		nativeSceneCameraParams[9] = viewportHeight;
		nativeSceneCameraParams[10] = NATIVE_SCENE_PROJECTION_NEAR_CLIP;
		nativeSceneCameraParams[11] = NATIVE_SCENE_DEPTH_NEAR;
		nativeSceneCameraParams[12] = NATIVE_SCENE_DEPTH_SCALE;
		nativeSceneCameraParams[13] = nativeSceneDynamicVertexStart;
		nativeSceneCameraParams[14] = nativeSceneDynamicNoDepthVertexStart;
		nativeSceneCameraParams[15] = isNativeSortedNoDepthDepthWritebackEnabled() ? 1f : 0f;
		return nativeSceneCameraParams;
	}

	private DepthCameraState captureDepthCameraState()
	{
		if (client.isGpu())
		{
			float cameraX = (float) client.getCameraFpX();
			float cameraY = (float) client.getCameraFpY();
			float cameraZ = (float) client.getCameraFpZ();
			float sinYaw = (float) Math.sin(client.getCameraFpYaw());
			float cosYaw = (float) Math.cos(client.getCameraFpYaw());
			float sinPitch = (float) Math.sin(client.getCameraFpPitch());
			float cosPitch = (float) Math.cos(client.getCameraFpPitch());
			return new DepthCameraState(cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch);
		}

		final double angleUnit = (Math.PI * 2.0) / 2048.0;
		float cameraX = client.getCameraX();
		float cameraY = client.getCameraY();
		float cameraZ = client.getCameraZ();
		float sinYaw = (float) Math.sin(client.getCameraYaw() * angleUnit);
		float cosYaw = (float) Math.cos(client.getCameraYaw() * angleUnit);
		float sinPitch = (float) Math.sin(client.getCameraPitch() * angleUnit);
		float cosPitch = (float) Math.cos(client.getCameraPitch() * angleUnit);
		return new DepthCameraState(cameraX, cameraY, cameraZ, sinYaw, cosYaw, sinPitch, cosPitch);
	}

	private static final class DepthCameraState
	{
		private final float cameraX;
		private final float cameraY;
		private final float cameraZ;
		private final float sinYaw;
		private final float cosYaw;
		private final float sinPitch;
		private final float cosPitch;

		private DepthCameraState(float cameraX, float cameraY, float cameraZ,
			float sinYaw, float cosYaw, float sinPitch, float cosPitch)
		{
			this.cameraX = cameraX;
			this.cameraY = cameraY;
			this.cameraZ = cameraZ;
			this.sinYaw = sinYaw;
			this.cosYaw = cosYaw;
			this.sinPitch = sinPitch;
			this.cosPitch = cosPitch;
		}
	}

	private static float computeProjectedDepth01(int localX, int localY, int worldHeight,
		float cameraX, float cameraY, float cameraZ,
		float sinYaw, float cosYaw, float sinPitch, float cosPitch)
	{
		float dx = localX - cameraX;
		float dy = localY - cameraY;
		float dz = worldHeight - cameraZ;

		float yYaw = (dy * cosYaw) - (dx * sinYaw);
		float cameraDepth = (yYaw * cosPitch) + (dz * sinPitch);
		if (!Float.isFinite(cameraDepth))
		{
			return 1f;
		}

		return computeProjectedDepthFromCameraDepth(cameraDepth);
	}

	private static float computeProjectedDepthFromCameraDepth(float cameraDepth)
	{
		if (!Float.isFinite(cameraDepth))
		{
			return 1f;
		}

		// Treat behind-near-plane points as far depth to avoid unstable occlusion artifacts
		// when projections briefly cross the camera during fast camera pans.
		if (cameraDepth <= NATIVE_SCENE_DEPTH_NEAR)
		{
			return 1f;
		}

		return clamp01((cameraDepth - NATIVE_SCENE_DEPTH_NEAR) / NATIVE_SCENE_DEPTH_SCALE);
	}

	private int computeNativeScenePitchCullBoost()
	{
		int pitch = client.getCameraPitch();
		int boost = (pitch - NATIVE_SCENE_CULL_PITCH_BOOST_START) / NATIVE_SCENE_CULL_PITCH_BOOST_DIVISOR;
		return clampInt(boost, 0, NATIVE_SCENE_CULL_PITCH_BOOST_MAX);
	}

	private static int computeNativeSceneViewportCullBoost(int viewportWidth, int viewportHeight)
	{
		int viewportMax = Math.max(viewportWidth, viewportHeight);
		int boost = (viewportMax - NATIVE_SCENE_CULL_VIEWPORT_BOOST_START_PX) / NATIVE_SCENE_CULL_VIEWPORT_BOOST_DIVISOR_PX;
		return clampInt(boost, 0, NATIVE_SCENE_CULL_VIEWPORT_BOOST_MAX);
	}

	private static Tile getSceneTile(Tile[][][] sceneTiles, int plane, int x, int y)
	{
		if (sceneTiles == null || plane < 0 || plane >= sceneTiles.length)
		{
			return null;
		}

		Tile[][] planeTiles = sceneTiles[plane];
		if (planeTiles == null || x < 0 || x >= planeTiles.length)
		{
			return null;
		}

		Tile[] row = planeTiles[x];
		if (row == null || y < 0 || y >= row.length)
		{
			return null;
		}

		return row[y];
	}

	private static int computeCenteredOffset(int sourceSize, int targetSize)
	{
		if (sourceSize <= targetSize || targetSize <= 0)
		{
			return 0;
		}

		int extra = sourceSize - targetSize;
		return Math.max(0, (extra + 1) / 2);
	}

	private static int computeSceneTileOffsetX(Tile[][][] sceneTiles, int plane, int sceneWidth)
	{
		if (sceneTiles == null || plane < 0 || plane >= sceneTiles.length || sceneWidth <= 0)
		{
			return 0;
		}

		Tile[][] planeTiles = sceneTiles[plane];
		if (planeTiles == null)
		{
			return 0;
		}

		return computeCenteredOffset(planeTiles.length, sceneWidth);
	}

	private static int computeSceneTileOffsetY(Tile[][][] sceneTiles, int plane, int sceneHeight)
	{
		if (sceneTiles == null || plane < 0 || plane >= sceneTiles.length || sceneHeight <= 0)
		{
			return 0;
		}

		Tile[][] planeTiles = sceneTiles[plane];
		if (planeTiles == null || planeTiles.length == 0)
		{
			return 0;
		}

		for (Tile[] row : planeTiles)
		{
			if (row != null && row.length > 0)
			{
				return computeCenteredOffset(row.length, sceneHeight);
			}
		}

		return 0;
	}

	private static int[][][] buildCenteredSceneHeightView(int[][][] sourceHeights, int sceneWidth, int sceneHeight,
		int offsetX, int offsetY)
	{
		if (sourceHeights == null || sourceHeights.length == 0)
		{
			return sourceHeights;
		}

		int targetWidth = sceneWidth + 1;
		int targetHeight = sceneHeight + 1;
		int[][][] view = new int[sourceHeights.length][targetWidth][targetHeight];
		for (int plane = 0; plane < sourceHeights.length; plane++)
		{
			int[][] sourcePlane = sourceHeights[plane];
			if (sourcePlane == null || sourcePlane.length == 0)
			{
				continue;
			}

			for (int x = 0; x < targetWidth; x++)
			{
				int sourceX = clampInt(x + offsetX, 0, sourcePlane.length - 1);
				int[] sourceRow = sourcePlane[sourceX];
				if (sourceRow == null || sourceRow.length == 0)
				{
					continue;
				}
				for (int y = 0; y < targetHeight; y++)
				{
					int sourceY = clampInt(y + offsetY, 0, sourceRow.length - 1);
					view[plane][x][y] = sourceRow[sourceY];
				}
			}
		}

		return view;
	}

	private static Tile[][][] buildCenteredSceneTileView(Tile[][][] sourceTiles, int sceneWidth, int sceneHeight,
		int offsetX, int offsetY)
	{
		if (sourceTiles == null || sourceTiles.length == 0)
		{
			return sourceTiles;
		}

		Tile[][][] view = new Tile[sourceTiles.length][sceneWidth][sceneHeight];
		for (int plane = 0; plane < sourceTiles.length; plane++)
		{
			Tile[][] sourcePlane = sourceTiles[plane];
			if (sourcePlane == null || sourcePlane.length == 0)
			{
				continue;
			}

			for (int x = 0; x < sceneWidth; x++)
			{
				int sourceX = clampInt(x + offsetX, 0, sourcePlane.length - 1);
				Tile[] sourceRow = sourcePlane[sourceX];
				if (sourceRow == null || sourceRow.length == 0)
				{
					continue;
				}
				for (int y = 0; y < sceneHeight; y++)
				{
					int sourceY = clampInt(y + offsetY, 0, sourceRow.length - 1);
					view[plane][x][y] = sourceRow[sourceY];
				}
			}
		}

		return view;
	}

	private static int resolveSceneTileTextureId(Tile tile)
	{
		if (tile == null)
		{
			return -1;
		}

		SceneTilePaint paint = tile.getSceneTilePaint();
		if (paint != null && paint.getTexture() >= 0)
		{
			return paint.getTexture();
		}

		SceneTileModel model = tile.getSceneTileModel();
		if (model != null)
		{
			int[] triangleTextureIds = model.getTriangleTextureId();
			if (triangleTextureIds != null)
			{
				int bestTextureId = -1;
				int bestCount = 0;
				for (int i = 0; i < triangleTextureIds.length; i++)
				{
					int textureId = triangleTextureIds[i];
					if (textureId < 0)
					{
						continue;
					}

					int count = 1;
					for (int j = i + 1; j < triangleTextureIds.length; j++)
					{
						if (triangleTextureIds[j] == textureId)
						{
							count++;
						}
					}

					if (count > bestCount)
					{
						bestCount = count;
						bestTextureId = textureId;
					}
				}

				if (bestTextureId >= 0)
				{
					return bestTextureId;
				}
			}
		}

		return -1;
	}

	private void resetNativeTerrainTextureAtlas()
	{
		nativeTerrainTextureAtlasVersion++;
		if (nativeTerrainTextureAtlasVersion <= 0)
		{
			nativeTerrainTextureAtlasVersion = 1;
		}

		nativeTerrainTextureSlotCache.clear();
		nativeTerrainTextureCutoutCache.clear();
		nativeTerrainTextureSliceCount = 1; // slot 0 = white fallback
		loggedNativeTerrainTextureAtlasFullNotice = false;

		int slicePixels = TERRAIN_TEXTURE_SLICE_SIZE * TERRAIN_TEXTURE_SLICE_SIZE;
		int requiredPixels = slicePixels * MAX_TERRAIN_TEXTURE_SLOTS;
		nativeTerrainTextureAtlasPixels = new int[requiredPixels];
		Arrays.fill(nativeTerrainTextureAtlasPixels, 0, slicePixels, 0xFFFFFFFF);
	}

	private void ensureNativeTerrainTextureAtlasInitialized()
	{
		if (nativeTerrainTextureSliceCount > 0 && nativeTerrainTextureAtlasPixels.length >=
			(TERRAIN_TEXTURE_SLICE_SIZE * TERRAIN_TEXTURE_SLICE_SIZE * MAX_TERRAIN_TEXTURE_SLOTS))
		{
			return;
		}

		resetNativeTerrainTextureAtlas();
	}

	private float resolveNativeTextureSlotById(int textureId, TextureProvider textureProvider)
	{
		if (!isNativeTextureSamplingEnabled())
		{
			if (!loggedNativeTerrainTextureSamplingDisabledNotice)
			{
				loggedNativeTerrainTextureSamplingDisabledNotice = true;
				log.info("Native terrain texture sampling disabled; using texture default-color tint path");
			}
			return 0f;
		}

		ensureNativeTerrainTextureAtlasInitialized();
		if (textureProvider == null || textureId < 0)
		{
			return 0f;
		}

		Integer cached = nativeTerrainTextureSlotCache.get(textureId);
		if (cached != null)
		{
			return cached.floatValue();
		}

		if (nativeTerrainTextureSliceCount >= MAX_TERRAIN_TEXTURE_SLOTS)
		{
			if (!loggedNativeTerrainTextureAtlasFullNotice)
			{
				loggedNativeTerrainTextureAtlasFullNotice = true;
				log.warn("Native terrain texture atlas full (maxSlots={}); additional textureIds will fall back to white",
					MAX_TERRAIN_TEXTURE_SLOTS);
			}
			return 0f;
		}

		int[] slicePixels = nativeTerrainTextureSliceCache.get(textureId);
		if (slicePixels == null)
		{
			slicePixels = buildNativeTerrainTextureSlice(textureProvider, textureId);
			if (slicePixels == null)
			{
				return 0f;
			}
			nativeTerrainTextureSliceCache.put(textureId, slicePixels);
		}

		int slot = nativeTerrainTextureSliceCount++;
		nativeTerrainTextureSlotCache.put(textureId, slot);

		int sliceLength = TERRAIN_TEXTURE_SLICE_SIZE * TERRAIN_TEXTURE_SLICE_SIZE;
		System.arraycopy(slicePixels, 0, nativeTerrainTextureAtlasPixels, slot * sliceLength, sliceLength);
		nativeTerrainTextureAtlasVersion++;
		if (nativeTerrainTextureAtlasVersion <= 0)
		{
			nativeTerrainTextureAtlasVersion = 1;
		}
		if (!loggedNativeTerrainTextureNotice)
		{
			loggedNativeTerrainTextureNotice = true;
			log.info("Native terrain texturing active (textureId={} slot={} slice={}x{})",
				textureId, slot, TERRAIN_TEXTURE_SLICE_SIZE, TERRAIN_TEXTURE_SLICE_SIZE);
		}
		if (!loggedNativeTerrainUvTextureNotice)
		{
			loggedNativeTerrainUvTextureNotice = true;
			log.info("Native terrain UV texturing active (vertex layout includes uv + texture slot)");
		}
		return (float) slot;
	}

	private float resolveSceneTileTextureSlot(Tile tile, TextureProvider textureProvider)
	{
		int textureId = resolveSceneTileTextureId(tile);
		return resolveNativeTextureSlotById(textureId, textureProvider);
	}

	private int resolveSceneTileTextureTintRgb(Tile tile, TextureProvider textureProvider)
	{
		int textureId = resolveSceneTileTextureId(tile);
		return resolveTextureTintRgbById(textureId, textureProvider);
	}

	private int resolveTextureTintRgbById(int textureId, TextureProvider textureProvider)
	{
		if (textureProvider == null || textureId < 0)
		{
			return -1;
		}

		int defaultColor = textureProvider.getDefaultColor(textureId);
		if (defaultColor == -1)
		{
			return -1;
		}

		return defaultColor & 0x00FFFFFF;
	}

	private int[] buildNativeTerrainTextureSlice(TextureProvider textureProvider, int textureId)
	{
		int[] pixels = textureProvider.load(textureId);
		if (pixels == null || pixels.length <= 0)
		{
			return null;
		}

		int sourceWidth = (int) Math.sqrt(pixels.length);
		int sourceHeight = sourceWidth;
		if (sourceWidth <= 0 || sourceWidth * sourceHeight != pixels.length)
		{
			sourceWidth = pixels.length;
			sourceHeight = 1;
		}

		int[] downsampled = new int[TERRAIN_TEXTURE_SLICE_SIZE * TERRAIN_TEXTURE_SLICE_SIZE];
		int sourceMaxX = Math.max(0, sourceWidth - 1);
		int sourceMaxY = Math.max(0, sourceHeight - 1);
		int targetMax = Math.max(1, TERRAIN_TEXTURE_SLICE_SIZE - 1);

		for (int y = 0; y < TERRAIN_TEXTURE_SLICE_SIZE; y++)
		{
			int sourceY = (int) ((long) y * sourceMaxY / targetMax);
			int sourceRowOffset = sourceY * sourceWidth;
			for (int x = 0; x < TERRAIN_TEXTURE_SLICE_SIZE; x++)
			{
				int sourceX = (int) ((long) x * sourceMaxX / targetMax);
				int c = pixels[sourceRowOffset + sourceX];
				downsampled[(y * TERRAIN_TEXTURE_SLICE_SIZE) + x] = c;
			}
		}

		return downsampled;
	}

	private boolean isLikelyAlphaCutoutTexture(int textureId, TextureProvider textureProvider)
	{
		if (textureProvider == null || textureId < 0)
		{
			return false;
		}

		Boolean cached = nativeTerrainTextureCutoutCache.get(textureId);
		if (cached != null)
		{
			return cached;
		}

		int[] pixels = nativeTerrainTextureSliceCache.get(textureId);
		if (pixels == null)
		{
			pixels = buildNativeTerrainTextureSlice(textureProvider, textureId);
			if (pixels == null || pixels.length == 0)
			{
				nativeTerrainTextureCutoutCache.put(textureId, false);
				return false;
			}
			nativeTerrainTextureSliceCache.put(textureId, pixels);
		}

		int nearBlack = 0;
		int nearWhite = 0;
		int vivid = 0;
		int lowAlpha = 0;
		for (int i = 0; i < pixels.length; i++)
		{
			int c = pixels[i];
			int a = (c >>> 24) & 0xFF;
			int r = (c >>> 16) & 0xFF;
			int g = (c >>> 8) & 0xFF;
			int b = c & 0xFF;

			if (a < 32)
			{
				lowAlpha++;
			}

			int peak = Math.max(r, Math.max(g, b));
			int valley = Math.min(r, Math.min(g, b));
			int chroma = peak - valley;
			boolean matteBlack = peak <= 14;
			boolean matteWhite = valley >= 241 && chroma <= 20;
			if (matteBlack)
			{
				nearBlack++;
			}
			else if (matteWhite)
			{
				nearWhite++;
			}
			else if (chroma >= 28)
			{
				vivid++;
			}
		}

		float invTotal = 1f / (float) pixels.length;
		float matteRatio = (nearBlack + nearWhite) * invTotal;
		float vividRatio = vivid * invTotal;
		float lowAlphaRatio = lowAlpha * invTotal;
		boolean cutout = (lowAlphaRatio > 0.08f && vividRatio > 0.05f)
			|| (matteRatio > 0.30f && vividRatio > 0.08f);
		nativeTerrainTextureCutoutCache.put(textureId, cutout);
		return cutout;
	}

	private boolean buildProjectedTerrainPreview()
	{
		Scene scene = client.getScene();
		if (scene == null)
		{
			logTerrainPreviewMessage("Projected terrain skipped: scene is null");
			return false;
		}

		int[][][] tileHeights = scene.getTileHeights();
		int plane = client.getPlane();
		if (tileHeights == null || plane < 0 || plane >= tileHeights.length)
		{
			logTerrainPreviewMessage(String.format(
				"Projected terrain skipped: invalid tile heights/plane (tileHeights=%s plane=%d levels=%d)",
				tileHeights == null ? "null" : "present",
				plane,
				tileHeights == null ? 0 : tileHeights.length));
			return false;
		}

		int[][] planeHeights = tileHeights[plane];
		if (planeHeights == null || planeHeights.length < 2 || planeHeights[0] == null || planeHeights[0].length < 2)
		{
			logTerrainPreviewMessage(String.format(
				"Projected terrain skipped: invalid plane heights (planeRows=%d firstRowCols=%d)",
				planeHeights == null ? 0 : planeHeights.length,
				(planeHeights == null || planeHeights.length == 0 || planeHeights[0] == null) ? 0 : planeHeights[0].length));
			return false;
		}

		int viewportWidth = client.getViewportWidth();
		int viewportHeight = client.getViewportHeight();
		int viewportXOffset = client.getViewportXOffset();
		int viewportYOffset = client.getViewportYOffset();
		if (viewportWidth < 1 || viewportHeight < 1)
		{
			CanvasMetrics canvasMetrics = computeCanvasMetrics(client.getCanvas());
			viewportWidth = canvasMetrics.widthPixels;
			viewportHeight = canvasMetrics.heightPixels;
			viewportXOffset = 0;
			viewportYOffset = 0;
			logTerrainPreviewMessage(String.format(
				"Projected terrain viewport unavailable (%dx%d); using canvas fallback (%dx%d)",
				client.getViewportWidth(), client.getViewportHeight(),
				viewportWidth, viewportHeight));
		}
		if (viewportWidth < 1 || viewportHeight < 1)
		{
			logTerrainPreviewMessage(String.format(
				"Projected terrain skipped: no drawable viewport/canvas dimensions (viewport=%dx%d canvas=%dx%d)",
				client.getViewportWidth(), client.getViewportHeight(),
				client.getCanvasWidth(), client.getCanvasHeight()));
			return false;
		}

		int projectedScalePercent = clampInt(config.projectedTerrainResolutionPercent(),
			PROJECTED_TERRAIN_SCALE_MIN_PERCENT,
			PROJECTED_TERRAIN_SCALE_MAX_PERCENT);
		float projectedScale = projectedScalePercent / 100f;
		int previewWidth = clampInt(Math.round(viewportWidth * projectedScale),
			PROJECTED_TERRAIN_MIN_DIMENSION, PROJECTED_TERRAIN_MAX_DIMENSION);
		int previewHeight = clampInt(Math.round(viewportHeight * projectedScale),
			PROJECTED_TERRAIN_MIN_DIMENSION, PROJECTED_TERRAIN_MAX_DIMENSION);
		if (previewWidth < 1 || previewHeight < 1)
		{
			return false;
		}

		int pixelCount = previewWidth * previewHeight;
		if (terrainPreviewPixels == null || terrainPreviewPixels.length != pixelCount)
		{
			terrainPreviewPixels = new int[pixelCount];
		}
		if (terrainPreviewDepth == null || terrainPreviewDepth.length != pixelCount)
		{
			terrainPreviewDepth = new float[pixelCount];
		}
		terrainPreviewWidth = previewWidth;
		terrainPreviewHeight = previewHeight;

		int minHeight = Integer.MAX_VALUE;
		int maxHeight = Integer.MIN_VALUE;
		int sceneWidth = Math.min(Perspective.SCENE_SIZE, planeHeights.length - 1);
		int sceneHeight = Math.min(Perspective.SCENE_SIZE, planeHeights[0].length - 1);
		for (int y = 0; y < sceneHeight; y++)
		{
			for (int x = 0; x < sceneWidth; x++)
			{
				int averageHeight = averageTileHeight(planeHeights, x, y);
				if (averageHeight < minHeight)
				{
					minHeight = averageHeight;
				}
				if (averageHeight > maxHeight)
				{
					maxHeight = averageHeight;
				}
			}
		}

		int background = 0xFF11151A;
		for (int i = 0; i < pixelCount; i++)
		{
			terrainPreviewPixels[i] = background;
			terrainPreviewDepth[i] = Float.POSITIVE_INFINITY;
		}

		int cameraX = client.getCameraX();
		int cameraY = client.getCameraY();
		int cameraZ = client.getCameraZ();
		int heightRange = Math.max(1, maxHeight - minHeight);
		int plottedPoints = 0;
		int attemptedPoints = 0;
		int nullProjectedPoints = 0;
		int clippedProjectedPoints = 0;

		for (int sceneY = 0; sceneY < sceneHeight; sceneY++)
		{
			for (int sceneX = 0; sceneX < sceneWidth; sceneX++)
			{
				attemptedPoints++;
				int averageHeight = averageTileHeight(planeHeights, sceneX, sceneY);
				LocalPoint localPoint = LocalPoint.fromScene(sceneX, sceneY, scene);
				if (localPoint == null)
				{
					nullProjectedPoints++;
					continue;
				}

				int localX = localPoint.getX();
				int localZ = localPoint.getY();
				net.runelite.api.Point projected = Perspective.localToCanvas(client, localPoint, plane);
				if (projected == null)
				{
					nullProjectedPoints++;
					continue;
				}

				int screenX = projected.getX() - viewportXOffset;
				int screenY = projected.getY() - viewportYOffset;
				if (screenX < 0 || screenX >= viewportWidth || screenY < 0 || screenY >= viewportHeight)
				{
					clippedProjectedPoints++;
					continue;
				}

				int previewX = (screenX * previewWidth) / viewportWidth;
				int previewY = (screenY * previewHeight) / viewportHeight;
				if (previewX < 0 || previewX >= previewWidth || previewY < 0 || previewY >= previewHeight)
				{
					continue;
				}

				float dx = localX - cameraX;
				float dy = averageHeight - cameraY;
				float dz = localZ - cameraZ;
				float depth = (dx * dx) + (dy * dy) + (dz * dz);

				int slope = tileSlope(planeHeights, sceneX, sceneY);
				int normalized = (averageHeight - minHeight) * 255 / heightRange;
				int shaded = clampColor(normalized - Math.min(96, slope / 5));
				int r = clampColor((int) (shaded * 0.46f) + 26);
				int g = clampColor((int) (shaded * 0.78f) + 34);
				int b = clampColor((int) (shaded * 0.38f) + 24);
				int argb = 0xFF000000 | (r << 16) | (g << 8) | b;

				for (int y = previewY - PROJECTED_POINT_RADIUS_PX; y <= previewY + PROJECTED_POINT_RADIUS_PX; y++)
				{
					if (y < 0 || y >= previewHeight)
					{
						continue;
					}

					int rowOffset = y * previewWidth;
					for (int x = previewX - PROJECTED_POINT_RADIUS_PX; x <= previewX + PROJECTED_POINT_RADIUS_PX; x++)
					{
						if (x < 0 || x >= previewWidth)
						{
							continue;
						}

						int index = rowOffset + x;
						if (depth < terrainPreviewDepth[index])
						{
							terrainPreviewDepth[index] = depth;
							terrainPreviewPixels[index] = argb;
							plottedPoints++;
						}
					}
				}
			}
		}

		Player localPlayer = client.getLocalPlayer();
		if (localPlayer != null && localPlayer.getLocalLocation() != null)
		{
			LocalPoint location = localPlayer.getLocalLocation();
				net.runelite.api.Point projectedPlayer = Perspective.localToCanvas(client, location, plane);
			if (projectedPlayer != null)
			{
				int sx = projectedPlayer.getX() - viewportXOffset;
				int sy = projectedPlayer.getY() - viewportYOffset;
				int px = (sx * previewWidth) / viewportWidth;
				int py = (sy * previewHeight) / viewportHeight;
				for (int dy = -TERRAIN_PREVIEW_MARKER_RADIUS; dy <= TERRAIN_PREVIEW_MARKER_RADIUS; dy++)
				{
					int y = py + dy;
					if (y < 0 || y >= previewHeight)
					{
						continue;
					}

					int rowOffset = y * previewWidth;
					for (int dx = -TERRAIN_PREVIEW_MARKER_RADIUS; dx <= TERRAIN_PREVIEW_MARKER_RADIUS; dx++)
					{
						int x = px + dx;
						if (x < 0 || x >= previewWidth)
						{
							continue;
						}

						terrainPreviewPixels[rowOffset + x] = (dx == 0 && dy == 0) ? 0xFFFF4D4D : 0xFFFFFFFF;
					}
				}
			}
		}

		if (plottedPoints > 0)
		{
			return true;
		}

			logTerrainPreviewMessage(String.format(
				"Projected terrain had no visible points (attempted=%d null=%d clipped=%d viewport=%dx%d offset=%d,%d preview=%dx%d scale=%d%% camera=%d,%d,%d)",
				attemptedPoints, nullProjectedPoints, clippedProjectedPoints,
				viewportWidth, viewportHeight, viewportXOffset, viewportYOffset,
				previewWidth, previewHeight, projectedScalePercent,
				cameraX, cameraY, cameraZ));
			return false;
		}

	private boolean buildTerrainPreview()
	{
		Scene scene = client.getScene();
		if (scene == null)
		{
			return false;
		}

		int[][][] tileHeights = scene.getTileHeights();
		int plane = client.getPlane();
		if (tileHeights == null || plane < 0 || plane >= tileHeights.length)
		{
			return false;
		}

		int[][] planeHeights = tileHeights[plane];
		if (planeHeights == null || planeHeights.length < 2 || planeHeights[0] == null || planeHeights[0].length < 2)
		{
			return false;
		}

		int previewWidth = Math.min(Perspective.SCENE_SIZE, planeHeights.length - 1);
		int previewHeight = Math.min(Perspective.SCENE_SIZE, planeHeights[0].length - 1);
		if (previewWidth < 1 || previewHeight < 1)
		{
			return false;
		}

		int pixelCount = previewWidth * previewHeight;
		if (terrainPreviewPixels == null || terrainPreviewPixels.length != pixelCount)
		{
			terrainPreviewPixels = new int[pixelCount];
		}
		terrainPreviewWidth = previewWidth;
		terrainPreviewHeight = previewHeight;

		int minHeight = Integer.MAX_VALUE;
		int maxHeight = Integer.MIN_VALUE;
		for (int y = 0; y < previewHeight; y++)
		{
			for (int x = 0; x < previewWidth; x++)
			{
				int averageHeight = averageTileHeight(planeHeights, x, y);
				if (averageHeight < minHeight)
				{
					minHeight = averageHeight;
				}
				if (averageHeight > maxHeight)
				{
					maxHeight = averageHeight;
				}
			}
		}

		int heightRange = Math.max(1, maxHeight - minHeight);
		for (int y = 0; y < previewHeight; y++)
		{
			for (int x = 0; x < previewWidth; x++)
			{
				int averageHeight = averageTileHeight(planeHeights, x, y);
				int slope = tileSlope(planeHeights, x, y);
				int normalized = (averageHeight - minHeight) * 255 / heightRange;
				int shaded = clampColor(normalized - Math.min(80, slope / 6));
				int r = clampColor((int) (shaded * 0.62f) + 26);
				int g = clampColor((int) (shaded * 0.88f) + 32);
				int b = clampColor((int) (shaded * 0.52f) + 30);

				int index = (previewHeight - 1 - y) * previewWidth + x;
				terrainPreviewPixels[index] = 0xFF000000 | (r << 16) | (g << 8) | b;
			}
		}

		Player localPlayer = client.getLocalPlayer();
		if (localPlayer != null)
		{
			LocalPoint localLocation = localPlayer.getLocalLocation();
			if (localLocation != null)
			{
				int markerX = localLocation.getSceneX();
				int markerY = localLocation.getSceneY();
				for (int dy = -TERRAIN_PREVIEW_MARKER_RADIUS; dy <= TERRAIN_PREVIEW_MARKER_RADIUS; dy++)
				{
					int y = markerY + dy;
					if (y < 0 || y >= previewHeight)
					{
						continue;
					}

					for (int dx = -TERRAIN_PREVIEW_MARKER_RADIUS; dx <= TERRAIN_PREVIEW_MARKER_RADIUS; dx++)
					{
						int x = markerX + dx;
						if (x < 0 || x >= previewWidth)
						{
							continue;
						}

						int index = (previewHeight - 1 - y) * previewWidth + x;
						terrainPreviewPixels[index] = (dx == 0 && dy == 0) ? 0xFFFF4D4D : 0xFFFFFFFF;
					}
				}
			}
		}

		return true;
	}

	private void logTerrainPreviewMessage(String message)
	{
		long now = System.nanoTime();
		if (now < nextTerrainPreviewLogNanos)
		{
			return;
		}

		nextTerrainPreviewLogNanos = now + TERRAIN_PREVIEW_LOG_THROTTLE_NS;
		log.info(message);
	}

	private static int averageTileHeight(int[][] heights, int x, int y)
	{
		int h00 = heights[x][y];
		int h10 = heights[x + 1][y];
		int h01 = heights[x][y + 1];
		int h11 = heights[x + 1][y + 1];
		return (h00 + h10 + h01 + h11) / 4;
	}

	private static int tileSlope(int[][] heights, int x, int y)
	{
		int h00 = heights[x][y];
		int h10 = heights[x + 1][y];
		int h01 = heights[x][y + 1];
		int dx = Math.abs(h10 - h00);
		int dy = Math.abs(h01 - h00);
		return dx + dy;
	}

	private static int clampColor(int value)
	{
		if (value < 0)
		{
			return 0;
		}
		if (value > 255)
		{
			return 255;
		}
		return value;
	}

	private static float clamp01(float value)
	{
		if (value < 0f)
		{
			return 0f;
		}
		if (value > 1f)
		{
			return 1f;
		}
		return value;
	}

	private static float clampFloat(float value, float min, float max)
	{
		if (value < min)
		{
			return min;
		}
		if (value > max)
		{
			return max;
		}
		return value;
	}

	private static int clampInt(int value, int min, int max)
	{
		if (value < min)
		{
			return min;
		}
		if (value > max)
		{
			return max;
		}
		return value;
	}

	private void logStartupEnvironmentOverrides()
	{
		if (loggedStartupEnvOverrides)
		{
			return;
		}

		log.info("Metal GPU startup env overrides: {}={}, {}={}",
			"RUNELITE_METAL_EXPERIMENTAL_GPU_FLAGS",
			describeEnvOverride("RUNELITE_METAL_EXPERIMENTAL_GPU_FLAGS"),
			"RUNELITE_METAL_FORCE_FRONTMOST",
			describeEnvOverride("RUNELITE_METAL_FORCE_FRONTMOST"));
		loggedStartupEnvOverrides = true;
	}

	private static String describeEnvOverride(String variableName)
	{
		String value = System.getenv(variableName);
		return (value == null || value.trim().isEmpty()) ? "unset" : value;
	}

	private boolean isNativeSortedNoDepthDepthWritebackEnabled()
	{
		return config.nativeSortedNoDepthDepthWritebackEnabled();
	}

	private static int nextSolidColorTestColor(long frameCounter)
	{
		int phase = (int) Math.floorMod(frameCounter / 20L, 4L);
		switch (phase)
		{
			case 0:
				return 0xFFFF0000;
			case 1:
				return 0xFF00FF00;
			case 2:
				return 0xFF0000FF;
			default:
				return 0xFFFFFF00;
		}
	}

	private static boolean isSolidColorTestOverrideEnabled()
	{
		String value = System.getenv("RUNELITE_METAL_SOLID_TEST");
		if (value == null)
		{
			return false;
		}

		String normalized = value.trim().toLowerCase();
		return "1".equals(normalized) || "true".equals(normalized) || "yes".equals(normalized) || "on".equals(normalized);
	}

	private boolean isSolidColorVisibilityTestEnabled()
	{
		String value = System.getenv("RUNELITE_METAL_SOLID_TEST");
		if (value == null)
		{
			return config.solidColorVisibilityTestEnabled();
		}

		String normalized = value.trim().toLowerCase();
		if ("0".equals(normalized) || "false".equals(normalized) || "no".equals(normalized) || "off".equals(normalized))
		{
			return false;
		}
		if ("1".equals(normalized) || "true".equals(normalized) || "yes".equals(normalized) || "on".equals(normalized))
		{
			return true;
		}

		return config.solidColorVisibilityTestEnabled();
	}

	private boolean isSoftwareSceneBaselineEnabled()
	{
		String value = System.getenv("RUNELITE_METAL_SCENE_BASELINE");
		if (value == null)
		{
			return config.softwareSceneBaselineEnabled();
		}

		String normalized = value.trim().toLowerCase();
		if ("0".equals(normalized) || "false".equals(normalized) || "no".equals(normalized) || "off".equals(normalized))
		{
			return false;
		}
		if ("1".equals(normalized) || "true".equals(normalized) || "yes".equals(normalized) || "on".equals(normalized))
		{
			return true;
		}

		return config.softwareSceneBaselineEnabled();
	}

	private boolean isExperimentalGpuCallbackFlagsEnabled()
	{
		String value = System.getenv("RUNELITE_METAL_EXPERIMENTAL_GPU_FLAGS");
		if (value == null)
		{
			return config.experimentalGpuCallbackFlagsEnabled();
		}

		String normalized = value.trim().toLowerCase();
		if ("0".equals(normalized) || "false".equals(normalized) || "no".equals(normalized) || "off".equals(normalized))
		{
			return false;
		}
		if ("1".equals(normalized) || "true".equals(normalized) || "yes".equals(normalized) || "on".equals(normalized))
		{
			return true;
		}

		return config.experimentalGpuCallbackFlagsEnabled();
	}

	private boolean isNativeTerrainGameStateEligible()
	{
		return client.getGameState() == GameState.LOGGED_IN;
	}

	private boolean buildProofOverlayFrame(CanvasMetrics metrics)
	{
		if (metrics == null)
		{
			return false;
		}

		int width = clampInt(metrics.widthPixels / 2, 320, 2048);
		int height = clampInt(metrics.heightPixels / 2, 180, 2048);
		if (width < 1 || height < 1)
		{
			return false;
		}

		int pixelCount = width * height;
		if (proofOverlayPixels.length != pixelCount)
		{
			proofOverlayPixels = new int[pixelCount];
		}

		int phase = (int) Math.floorMod(proofOverlayFrameCounter, 10_000L);
		int stripeSize = 24;
		for (int y = 0; y < height; y++)
		{
			int rowOffset = y * width;
			int yBand = ((y + (phase / 2)) / stripeSize) & 1;
			for (int x = 0; x < width; x++)
			{
				int xBand = ((x + phase) / stripeSize) & 1;
				boolean bright = (xBand ^ yBand) == 0;
				int r = bright ? 245 : 16;
				int g = bright ? 68 : 18;
				int b = bright ? 24 : 240;
				proofOverlayPixels[rowOffset + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
			}
		}

		applyProofOverlay(proofOverlayPixels, width, height, proofOverlayFrameCounter);
		proofOverlayWidth = width;
		proofOverlayHeight = height;
		return true;
	}

	private static void applyProofOverlay(int[] pixels, int width, int height, long frame)
	{
		if (pixels == null || width < 4 || height < 4 || pixels.length < width * height)
		{
			return;
		}

		int border = clampInt(Math.min(width, height) / 48, 2, 20);
		int accentA = 0xFFFF00FF; // Magenta
		int accentB = 0xFF00FFFF; // Cyan

		for (int y = 0; y < height; y++)
		{
			int rowOffset = y * width;
			boolean topBand = y < border;
			boolean bottomBand = y >= height - border;
			for (int x = 0; x < width; x++)
			{
				boolean leftBand = x < border;
				boolean rightBand = x >= width - border;
				if (topBand || bottomBand || leftBand || rightBand)
				{
					pixels[rowOffset + x] = (((x + y) & 1) == 0) ? accentA : accentB;
				}
			}
		}

		int barWidth = clampInt(width / 5, 24, Math.max(24, width - 4));
		int barHeight = clampInt(height / 40, 2, 8);
		int travel = Math.max(1, width - barWidth);
		int barX = (int) (Math.floorMod(frame, travel));
		int barY = border + 2;
		int barColor = 0xFFFFFF00; // Yellow

		for (int y = barY; y < Math.min(height - border, barY + barHeight); y++)
		{
			int rowOffset = y * width;
			for (int x = barX; x < Math.min(width - border, barX + barWidth); x++)
			{
				pixels[rowOffset + x] = barColor;
			}
		}
	}

	private void logUiSampleOnce(int[] pixels, int width, int height, int overlayColor)
	{
		if (loggedFirstUiSample)
		{
			return;
		}

		if (pixels == null || pixels.length == 0)
		{
			return;
		}

		loggedFirstUiSample = true;

		int first = pixels[0];
		int centerIndex = Math.min(pixels.length - 1, (Math.max(0, height / 2) * Math.max(1, width)) + Math.max(0, width / 2));
		int center = pixels[centerIndex];
		int last = pixels[pixels.length - 1];

		int step = Math.max(1, pixels.length / 2048);
		int nonZero = 0;
		int nonOpaqueAlpha = 0;
		int sampled = 0;
		for (int i = 0; i < pixels.length; i += step)
		{
			int value = pixels[i];
			sampled++;
			if (value != 0)
			{
				nonZero++;
			}

			if (((value >>> 24) & 0xFF) != 0xFF)
			{
				nonOpaqueAlpha++;
			}
		}

		log.info(
			"Metal UI sample: {}x{} pixels={} overlay=0x{} first=0x{} center=0x{} last=0x{} sampled={} nonZero={} nonOpaqueAlpha={}",
			width, height, pixels.length, Integer.toHexString(overlayColor),
			Integer.toHexString(first), Integer.toHexString(center), Integer.toHexString(last),
			sampled, nonZero, nonOpaqueAlpha
			);
	}

	private void updatePerformanceMetrics()
	{
		long now = System.nanoTime();
		if (perfLastFrameNanos > 0L)
		{
			long frameNanos = now - perfLastFrameNanos;
			if (frameNanos > 0L)
			{
				double frameMs = frameNanos / 1_000_000d;
				if (perfSmoothedFrameMs <= 0d)
				{
					perfSmoothedFrameMs = frameMs;
				}
				else
				{
					perfSmoothedFrameMs = (perfSmoothedFrameMs * 0.90d) + (frameMs * 0.10d);
				}
			}
		}
		perfLastFrameNanos = now;

		if (perfWindowStartNanos <= 0L)
		{
			perfWindowStartNanos = now;
		}
		perfFramesInWindow++;

		long elapsedNanos = now - perfWindowStartNanos;
		if (elapsedNanos >= TimeUnit.MILLISECONDS.toNanos(250))
		{
			perfMeasuredFps = (perfFramesInWindow * 1_000_000_000d) / Math.max(1d, elapsedNanos);
			perfWindowStartNanos = now;
			perfFramesInWindow = 0;
		}
	}

	static String formatPerfValue(double value)
	{
		if (!Double.isFinite(value) || value <= 0d)
		{
			return "--";
		}
		return String.format("%.1f", value);
	}

	boolean isPerformanceMetricsActive()
	{
		return running && rendererTakeoverActive;
	}

	double getMeasuredFps()
	{
		return perfMeasuredFps;
	}

	double getMeasuredFrameMs()
	{
		return perfSmoothedFrameMs;
	}

	double getPresentMeasuredFps()
	{
		return perfPresentMeasuredFps;
	}

	double getPresentMeasuredFrameMs()
	{
		return perfPresentSmoothedFrameMs;
	}

	double getSourceBuildMs()
	{
		return perfSourceBuildMs;
	}

	double getSourceTerrainBuildMs()
	{
		return perfSourceTerrainBuildMs;
	}

	double getSourceObjectBuildMs()
	{
		return perfSourceObjectBuildMs;
	}

	double getSourceEntityBuildMs()
	{
		return perfSourceEntityBuildMs;
	}

	double getSubmitMs()
	{
		return perfSubmitMs;
	}

	double getNativeFrameMs()
	{
		return perfNativeFrameMs;
	}

	double getNativeSceneMs()
	{
		return perfNativeSceneMs;
	}

	double getNativeUiUploadMs()
	{
		return perfNativeUiUploadMs;
	}

	double getNativeUiDrawMs()
	{
		return perfNativeUiDrawMs;
	}

	int getSceneVertexCount()
	{
		return perfSceneVertexCount;
	}

	int getSceneTerrainTriangleCount()
	{
		return perfSceneTerrainTriangleCount;
	}

	int getSceneObjectTriangleCount()
	{
		return perfSceneObjectTriangleCount;
	}

	int getSceneObjectModelCount()
	{
		return perfSceneObjectModelCount;
	}

	int getSceneEntityTriangleCount()
	{
		return perfSceneEntityTriangleCount;
	}

	int getSceneEntityModelCount()
	{
		return perfSceneEntityModelCount;
	}

	int getScenePlayerEntityCount()
	{
		return perfScenePlayerEntityCount;
	}

	int getSceneNpcEntityCount()
	{
		return perfSceneNpcEntityCount;
	}

	int getSceneTextureSliceCount()
	{
		return perfSceneTextureSliceCount;
	}

	boolean getTerrainTilesEnabled()
	{
		return isNativeTerrainTilesEnabled();
	}

	boolean getStaticObjectsEnabled()
	{
		return config.nativeObjectsEnabled();
	}

	boolean getRoofObjectsEnabled()
	{
		return isNativeRoofObjectsEnabled();
	}

	boolean getDynamicEntitiesEnabled()
	{
		return isNativeDynamicEntitiesEnabled();
	}

	boolean getPlayerEntitiesEnabled()
	{
		return isNativePlayerEntitiesEnabled();
	}

	boolean getNpcEntitiesEnabled()
	{
		return isNativeNpcEntitiesEnabled();
	}

	int getDynamicEntityBudget()
	{
		return getDynamicEntityTriangleBudget();
	}

	boolean getTextureSamplingEnabled()
	{
		return isNativeTextureSamplingEnabled();
	}

	boolean getDepthTestEnabled()
	{
		return config.nativeDepthTestEnabled();
	}

	boolean getAlphaPassEnabled()
	{
		return config.nativeAlphaPassEnabled();
	}

	boolean getUiKeyBlackCompositeEnabled()
	{
		return config.nativeUiKeyBlackCompositeEnabled();
	}

	boolean getHardwareRayTracingEnabled()
	{
		return config.nativeHardwareRayTracingEnabled();
	}

	int getSceneCullRadiusTiles()
	{
		return getNativeSceneCullRadiusTiles();
	}

	int getObjectCullRadiusBonusTiles()
	{
		return getNativeObjectCullRadiusBonusTiles();
	}

	String getFramePacingModeLabel()
	{
		MetalFramePacingMode mode = appliedFramePacingMode;
		if (mode == null)
		{
			mode = config.framePacingMode();
		}
		if (mode == null)
		{
			mode = MetalFramePacingMode.FOLLOW_DISPLAY;
		}
		return mode.toString();
	}

	private static CanvasInsetOffsets computeCanvasInsetOffsets(Canvas canvas)
	{
		if (canvas == null)
		{
			return new CanvasInsetOffsets(0, 0);
		}

		int offsetX = 0;
		int offsetY = 0;
		Container parent = canvas.getParent();
		while (parent != null)
		{
			if (parent instanceof Window)
			{
				Insets insets = ((Window) parent).getInsets();
				offsetX -= insets.left;
				offsetY -= insets.top;
				break;
			}

			offsetX += parent.getX();
			offsetY += parent.getY();
			parent = parent.getParent();
		}

		return new CanvasInsetOffsets(offsetX, offsetY);
	}

	private static CanvasMetrics computeCanvasMetrics(Canvas canvas)
	{
		if (canvas == null)
		{
			return new CanvasMetrics(1, 1, 1f, 1f);
		}

		GraphicsConfiguration graphicsConfiguration = canvas.getGraphicsConfiguration();
		AffineTransform transform = graphicsConfiguration == null
			? new AffineTransform()
			: graphicsConfiguration.getDefaultTransform();
		float scaleX = (float) transform.getScaleX();
		float scaleY = (float) transform.getScaleY();
		int widthPixels = Math.max(1, Math.round(canvas.getWidth() * scaleX));
		int heightPixels = Math.max(1, Math.round(canvas.getHeight() * scaleY));
		return new CanvasMetrics(widthPixels, heightPixels, scaleX, scaleY);
	}

	private static final class CanvasInsetOffsets
	{
		private final int offsetX;
		private final int offsetY;

		private CanvasInsetOffsets(int offsetX, int offsetY)
		{
			this.offsetX = offsetX;
			this.offsetY = offsetY;
		}
	}

	private static final class CanvasMetrics
	{
		private final int widthPixels;
		private final int heightPixels;
		private final float scaleX;
		private final float scaleY;

		private CanvasMetrics(int widthPixels, int heightPixels, float scaleX, float scaleY)
		{
			this.widthPixels = widthPixels;
			this.heightPixels = heightPixels;
			this.scaleX = scaleX;
			this.scaleY = scaleY;
		}
	}
}
