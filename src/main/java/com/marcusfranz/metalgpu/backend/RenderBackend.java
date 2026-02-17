package com.marcusfranz.metalgpu.backend;

public interface RenderBackend
{
	String name();

	void initialize(RenderBackendContext context) throws RenderBackendException;

	void resize(int widthPixels, int heightPixels, float scaleX, float scaleY) throws RenderBackendException;

	void configureInsets(int offsetX, int offsetY) throws RenderBackendException;

	void renderFrame(int overlayColor, int skyboxColor, int[] uiPixels, int uiWidth, int uiHeight, boolean useStagedUiUpload,
		boolean sceneTestTriangleEnabled, boolean forceClearOverlayColor,
		boolean nativeDepthTestEnabled, boolean nativeAlphaPassEnabled, boolean nativeUiKeyBlackCompositeEnabled,
		boolean nativeHardwareRayTracingEnabled,
		float[] sceneCameraParams,
		float[] sceneVertices, int sceneVertexCount,
		int[] sceneTextureAtlasPixels, int sceneTextureSliceCount, int sceneTextureAtlasVersion)
		throws RenderBackendException;

	default void configurePresentationMode(boolean followDisplayRefresh) throws RenderBackendException
	{
	}

	default double getPresentFps()
	{
		return 0d;
	}

	default double getPresentFrameMs()
	{
		return 0d;
	}

	default double getNativeFrameMs()
	{
		return 0d;
	}

	default double getNativeSceneMs()
	{
		return 0d;
	}

	default double getNativeUiUploadMs()
	{
		return 0d;
	}

	default double getNativeUiDrawMs()
	{
		return 0d;
	}

	void destroy();
}
