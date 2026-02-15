package com.marcusfranz.metalgpu;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import javax.inject.Inject;
import net.runelite.api.Point;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.OverlayUtil;

class MetalGpuPerformanceOverlay extends Overlay
{
	private static final int X_OFFSET = 8;
	private static final int Y_OFFSET = 20;
	private static final int LINE_HEIGHT = 14;

	private final MetalGpuPlugin plugin;
	private final MetalGpuConfig config;

	@Inject
	private MetalGpuPerformanceOverlay(MetalGpuPlugin plugin, MetalGpuConfig config)
	{
		this.plugin = plugin;
		this.config = config;
		setLayer(OverlayLayer.ABOVE_WIDGETS);
		setPosition(OverlayPosition.DYNAMIC);
		setPriority(PRIORITY_HIGH);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		if (!config.performanceOverlayEnabled() || !plugin.isPerformanceMetricsActive())
		{
			return null;
		}

		double drawFps = plugin.getMeasuredFps();
		double drawFrameMs = plugin.getMeasuredFrameMs();
		double presentFps = plugin.getPresentMeasuredFps();
		double presentFrameMs = plugin.getPresentMeasuredFrameMs();
		double buildFrameMs = plugin.getSourceBuildMs();
		double terrainBuildMs = plugin.getSourceTerrainBuildMs();
		double objectBuildMs = plugin.getSourceObjectBuildMs();
		double entityBuildMs = plugin.getSourceEntityBuildMs();
		double submitMs = plugin.getSubmitMs();
		double nativeFrameMs = plugin.getNativeFrameMs();
		double nativeSceneMs = plugin.getNativeSceneMs();
		double nativeUiUploadMs = plugin.getNativeUiUploadMs();
		double nativeUiDrawMs = plugin.getNativeUiDrawMs();
		int sceneVertexCount = plugin.getSceneVertexCount();
		int terrainTriangles = plugin.getSceneTerrainTriangleCount();
		int objectTriangles = plugin.getSceneObjectTriangleCount();
		int objectModels = plugin.getSceneObjectModelCount();
		int entityTriangles = plugin.getSceneEntityTriangleCount();
		int entityModels = plugin.getSceneEntityModelCount();
		int playerEntities = plugin.getScenePlayerEntityCount();
		int npcEntities = plugin.getSceneNpcEntityCount();
		int textureSlices = plugin.getSceneTextureSliceCount();
		String drawFpsText = "Draw FPS: " + MetalGpuPlugin.formatPerfValue(drawFps);
		String drawFrameText = "Draw: " + MetalGpuPlugin.formatPerfValue(drawFrameMs) + " ms";
		String presentFpsText = "Present FPS: " + MetalGpuPlugin.formatPerfValue(presentFps);
		String presentFrameText = "Present: " + MetalGpuPlugin.formatPerfValue(presentFrameMs) + " ms";
		String buildFrameText = "Build: " + MetalGpuPlugin.formatPerfValue(buildFrameMs) + " ms";
		String terrainBuildText = "Terrain Build: " + MetalGpuPlugin.formatPerfValue(terrainBuildMs) + " ms";
		String objectBuildText = "Object Build: " + MetalGpuPlugin.formatPerfValue(objectBuildMs) + " ms";
		String entityBuildText = "Entity Build: " + MetalGpuPlugin.formatPerfValue(entityBuildMs) + " ms";
		String submitFrameText = "Submit: " + MetalGpuPlugin.formatPerfValue(submitMs) + " ms";
		String nativeFrameText = "Native: " + MetalGpuPlugin.formatPerfValue(nativeFrameMs) + " ms";
		String nativeSceneText = "Scene: " + MetalGpuPlugin.formatPerfValue(nativeSceneMs) + " ms";
		String nativeUiUploadText = "UI Upload: " + MetalGpuPlugin.formatPerfValue(nativeUiUploadMs) + " ms";
		String nativeUiDrawText = "UI Draw: " + MetalGpuPlugin.formatPerfValue(nativeUiDrawMs) + " ms";
		String sceneMeshText = String.format("Mesh vtx=%d tri=%d/%d/%d obj=%d dyn=%d p=%d n=%d tex=%d",
			sceneVertexCount, terrainTriangles, objectTriangles, entityTriangles, objectModels, entityModels,
			playerEntities, npcEntities, textureSlices);
		String sceneConfigText = String.format("Scene cfg T:%s O:%s R:%s Dyn:%s P:%s N:%s Db:%d Tex:%s D:%s A:%s KB:%s RT:%s Cull:%d+%d",
			plugin.getTerrainTilesEnabled() ? "on" : "off",
			plugin.getStaticObjectsEnabled() ? "on" : "off",
			plugin.getRoofObjectsEnabled() ? "on" : "off",
			plugin.getDynamicEntitiesEnabled() ? "on" : "off",
			plugin.getPlayerEntitiesEnabled() ? "on" : "off",
			plugin.getNpcEntitiesEnabled() ? "on" : "off",
			plugin.getDynamicEntityBudget(),
			plugin.getTextureSamplingEnabled() ? "on" : "off",
			plugin.getDepthTestEnabled() ? "on" : "off",
			plugin.getAlphaPassEnabled() ? "on" : "off",
			plugin.getUiKeyBlackCompositeEnabled() ? "on" : "off",
			plugin.getHardwareRayTracingEnabled() ? "on" : "off",
			plugin.getSceneCullRadiusTiles(),
			plugin.getObjectCullRadiusBonusTiles());
		String pacingText = "Pacing: " + plugin.getFramePacingModeLabel();

		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET),
			drawFpsText,
			colorForFps(drawFps));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + LINE_HEIGHT),
			drawFrameText,
			colorForFrameMs(drawFrameMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 2)),
			presentFpsText,
			colorForFps(presentFps));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 3)),
			presentFrameText,
			colorForFrameMs(presentFrameMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 4)),
			buildFrameText,
			colorForFrameMs(buildFrameMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 5)),
			terrainBuildText,
			colorForFrameMs(terrainBuildMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 6)),
			objectBuildText,
			colorForFrameMs(objectBuildMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 7)),
			entityBuildText,
			colorForFrameMs(entityBuildMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 8)),
			submitFrameText,
			colorForFrameMs(submitMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 9)),
			nativeFrameText,
			colorForFrameMs(nativeFrameMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 10)),
			nativeSceneText,
			colorForFrameMs(nativeSceneMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 11)),
			nativeUiUploadText,
			colorForFrameMs(nativeUiUploadMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 12)),
			nativeUiDrawText,
			colorForFrameMs(nativeUiDrawMs));
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 13)),
			sceneMeshText,
			Color.WHITE);
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 14)),
			sceneConfigText,
			Color.WHITE);
		OverlayUtil.renderTextLocation(graphics,
			new Point(X_OFFSET, Y_OFFSET + (LINE_HEIGHT * 15)),
			pacingText,
			Color.WHITE);
		return null;
	}

	private static Color colorForFps(double fps)
	{
		if (!Double.isFinite(fps) || fps <= 0d)
		{
			return Color.LIGHT_GRAY;
		}
		if (fps >= 120d)
		{
			return new Color(80, 220, 120);
		}
		if (fps >= 60d)
		{
			return new Color(255, 215, 0);
		}
		return new Color(255, 110, 110);
	}

	private static Color colorForFrameMs(double frameMs)
	{
		if (!Double.isFinite(frameMs) || frameMs <= 0d)
		{
			return Color.LIGHT_GRAY;
		}
		if (frameMs <= 8.34d) // 120 fps
		{
			return new Color(80, 220, 120);
		}
		if (frameMs <= 16.67d) // 60 fps
		{
			return new Color(255, 215, 0);
		}
		return new Color(255, 110, 110);
	}
}
