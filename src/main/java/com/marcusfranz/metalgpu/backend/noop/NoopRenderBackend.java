package com.marcusfranz.metalgpu.backend.noop;

import com.marcusfranz.metalgpu.backend.RenderBackend;
import com.marcusfranz.metalgpu.backend.RenderBackendContext;
import com.marcusfranz.metalgpu.backend.RenderBackendException;

public final class NoopRenderBackend implements RenderBackend
{
	@Override
	public String name()
	{
		return "NoopRenderBackend";
	}

	@Override
	public void initialize(RenderBackendContext context)
	{
	}

	@Override
	public void resize(int widthPixels, int heightPixels, float scaleX, float scaleY)
	{
	}

	@Override
	public void configureInsets(int offsetX, int offsetY)
	{
	}

	@Override
	public void renderFrame(int overlayColor, int skyboxColor, int[] uiPixels, int uiWidth, int uiHeight, boolean useStagedUiUpload,
		boolean sceneTestTriangleEnabled, boolean forceClearOverlayColor,
		boolean nativeDepthTestEnabled, boolean nativeAlphaPassEnabled, boolean nativeUiKeyBlackCompositeEnabled,
		boolean nativeHardwareRayTracingEnabled,
		float[] sceneCameraParams,
		float[] sceneVertices, int sceneVertexCount,
		int[] sceneTextureAtlasPixels, int sceneTextureSliceCount, int sceneTextureAtlasVersion)
	{
	}

	@Override
	public void destroy()
	{
	}
}
