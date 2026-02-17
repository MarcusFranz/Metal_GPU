package com.marcusfranz.metalgpu.backend.metal;

import java.awt.Canvas;

final class MetalBridge
{
	private MetalBridge()
	{
	}

	static native long initialize(Canvas canvas, int widthPixels, int heightPixels, float scaleX, float scaleY);

	static native void resize(long backendHandle, int widthPixels, int heightPixels, float scaleX, float scaleY);

	static native void configureInsets(long backendHandle, int offsetX, int offsetY);

	static native void configurePresentation(long backendHandle, boolean followDisplayRefresh);

	static native void clearPresent(long backendHandle, int overlayColor, int skyboxColor, int[] uiPixels, int uiWidth, int uiHeight,
		boolean useStagedUiUpload, boolean sceneTestTriangleEnabled, boolean forceClearOverlayColor,
		boolean nativeDepthTestEnabled, boolean nativeAlphaPassEnabled, boolean nativeUiKeyBlackCompositeEnabled,
		boolean nativeHardwareRayTracingEnabled,
		float[] sceneCameraParams,
		float[] sceneVertices, int sceneVertexCount,
		int[] sceneTextureAtlasPixels, int sceneTextureSliceCount, int sceneTextureAtlasVersion);

	static native double getPresentFps(long backendHandle);

	static native double getPresentFrameMs(long backendHandle);

	static native double getNativeFrameMs(long backendHandle);

	static native double getNativeSceneMs(long backendHandle);

	static native double getNativeUiUploadMs(long backendHandle);

	static native double getNativeUiDrawMs(long backendHandle);

	static native void destroy(long backendHandle);
}
