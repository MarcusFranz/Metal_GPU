package com.marcusfranz.metalgpu.backend;

import java.awt.Canvas;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public final class MetalPluginController
{
	private RenderBackend backend;
	private boolean running;

	public synchronized void start(Canvas canvas, int widthPixels, int heightPixels, float scaleX, float scaleY)
		throws RenderBackendException
	{
		if (running)
		{
			return;
		}

		long startNanos = System.nanoTime();
		BackendType backendType = RenderBackendFactory.detectPreferredType();
		backend = RenderBackendFactory.create(backendType);
		try
		{
			log.info("Metal backend selected: {}", backend.name());
			backend.initialize(new RenderBackendContext(canvas, widthPixels, heightPixels, scaleX, scaleY));
			running = true;
		}
		catch (RenderBackendException ex)
		{
			try
			{
				backend.destroy();
			}
			catch (RuntimeException destroyEx)
			{
				log.warn("Backend destroy after failed initialize threw an exception", destroyEx);
			}
			backend = null;
			running = false;
			throw ex;
		}

		log.info("Metal backend startup metrics: initialized {} in {}ms", backend.name(),
			TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos));
	}

	public synchronized void onResize(int widthPixels, int heightPixels, float scaleX, float scaleY)
		throws RenderBackendException
	{
		if (!running)
		{
			return;
		}

		backend.resize(widthPixels, heightPixels, scaleX, scaleY);
	}

	public synchronized void onInsets(int offsetX, int offsetY) throws RenderBackendException
	{
		if (!running)
		{
			return;
		}

		backend.configureInsets(offsetX, offsetY);
	}

	public synchronized void onDrawFrame(int overlayColor, int skyboxColor, int[] uiPixels, int uiWidth, int uiHeight, boolean useStagedUiUpload,
		boolean sceneTestTriangleEnabled, boolean forceClearOverlayColor,
		boolean nativeDepthTestEnabled, boolean nativeAlphaPassEnabled, boolean nativeUiKeyBlackCompositeEnabled,
		boolean nativeHardwareRayTracingEnabled,
		float[] sceneCameraParams,
		float[] sceneVertices, int sceneVertexCount,
		int[] sceneTextureAtlasPixels, int sceneTextureSliceCount, int sceneTextureAtlasVersion) throws RenderBackendException
	{
		if (!running)
		{
			return;
		}

		backend.renderFrame(overlayColor, skyboxColor, uiPixels, uiWidth, uiHeight, useStagedUiUpload, sceneTestTriangleEnabled,
			forceClearOverlayColor, nativeDepthTestEnabled, nativeAlphaPassEnabled, nativeUiKeyBlackCompositeEnabled,
			nativeHardwareRayTracingEnabled,
			sceneCameraParams,
			sceneVertices, sceneVertexCount, sceneTextureAtlasPixels, sceneTextureSliceCount, sceneTextureAtlasVersion);
	}

	public synchronized void onPresentationMode(boolean followDisplayRefresh) throws RenderBackendException
	{
		if (!running)
		{
			return;
		}

		backend.configurePresentationMode(followDisplayRefresh);
	}

	public synchronized double getPresentFps()
	{
		if (!running)
		{
			return 0d;
		}

		return backend.getPresentFps();
	}

	public synchronized double getPresentFrameMs()
	{
		if (!running)
		{
			return 0d;
		}

		return backend.getPresentFrameMs();
	}

	public synchronized double getNativeFrameMs()
	{
		if (!running)
		{
			return 0d;
		}

		return backend.getNativeFrameMs();
	}

	public synchronized double getNativeSceneMs()
	{
		if (!running)
		{
			return 0d;
		}

		return backend.getNativeSceneMs();
	}

	public synchronized double getNativeUiUploadMs()
	{
		if (!running)
		{
			return 0d;
		}

		return backend.getNativeUiUploadMs();
	}

	public synchronized double getNativeUiDrawMs()
	{
		if (!running)
		{
			return 0d;
		}

		return backend.getNativeUiDrawMs();
	}

	public synchronized void stop()
	{
		if (!running)
		{
			return;
		}

		try
		{
			backend.destroy();
		}
		finally
		{
			backend = null;
			running = false;
		}
	}
}
