package com.marcusfranz.metalgpu.backend.metal;

import com.marcusfranz.metalgpu.backend.RenderBackend;
import com.marcusfranz.metalgpu.backend.RenderBackendContext;
import com.marcusfranz.metalgpu.backend.RenderBackendException;
import java.awt.Canvas;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public final class MetalRenderBackend implements RenderBackend
{
	private long backendHandle;

	@Override
	public String name()
	{
		return "MetalRenderBackend";
	}

	@Override
	public void initialize(RenderBackendContext context) throws RenderBackendException
	{
		long initializeStartNanos = System.nanoTime();

		try
		{
			NativeLibraryLoader.loadOnce();
			Canvas canvas = context.canvas();
			if (!isCanvasReadyForNativeInit(canvas))
			{
				throw new RenderBackendException("Canvas is not ready for native Metal attach: " + describeCanvas(canvas));
			}

			backendHandle = MetalBridge.initialize(
				canvas,
				context.widthPixels(),
				context.heightPixels(),
				context.scaleX(),
				context.scaleY()
			);
			if (backendHandle == 0L)
			{
				throw new RenderBackendException("Metal backend initialize returned null handle");
			}
		}
		catch (UnsatisfiedLinkError e)
		{
			throw new RenderBackendException("Failed to load Metal native library", e);
		}

		long initializeDurationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - initializeStartNanos);
		log.info("MetalRenderBackend initialized: handle=0x{} {}x{} ({}x{}) in {}ms",
			Long.toHexString(backendHandle), context.widthPixels(), context.heightPixels(), context.scaleX(), context.scaleY(),
			initializeDurationMs);
	}

	@Override
	public void resize(int widthPixels, int heightPixels, float scaleX, float scaleY) throws RenderBackendException
	{
		if (backendHandle == 0L)
		{
			throw new RenderBackendException("Metal backend is not initialized");
		}

		long resizeStartNanos = System.nanoTime();
		MetalBridge.resize(backendHandle, widthPixels, heightPixels, scaleX, scaleY);
		long resizeDurationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - resizeStartNanos);
		log.debug("MetalRenderBackend resized to {}x{} ({}x{}) in {}ms", widthPixels, heightPixels, scaleX, scaleY,
			resizeDurationMs);
	}

	@Override
	public void configureInsets(int offsetX, int offsetY) throws RenderBackendException
	{
		if (backendHandle == 0L)
		{
			throw new RenderBackendException("Metal backend is not initialized");
		}

		MetalBridge.configureInsets(backendHandle, offsetX, offsetY);
	}

	@Override
	public void configurePresentationMode(boolean followDisplayRefresh) throws RenderBackendException
	{
		if (backendHandle == 0L)
		{
			throw new RenderBackendException("Metal backend is not initialized");
		}

		MetalBridge.configurePresentation(backendHandle, followDisplayRefresh);
	}

	@Override
	public void renderFrame(int overlayColor, int skyboxColor, int[] uiPixels, int uiWidth, int uiHeight, boolean useStagedUiUpload,
		boolean sceneTestTriangleEnabled, boolean forceClearOverlayColor,
		boolean nativeDepthTestEnabled, boolean nativeAlphaPassEnabled, boolean nativeUiKeyBlackCompositeEnabled,
		boolean nativeHardwareRayTracingEnabled,
		float[] sceneCameraParams,
		float[] sceneVertices, int sceneVertexCount,
		int[] sceneTextureAtlasPixels, int sceneTextureSliceCount, int sceneTextureAtlasVersion) throws RenderBackendException
	{
		if (backendHandle == 0L)
		{
			throw new RenderBackendException("Metal backend is not initialized");
		}

		MetalBridge.clearPresent(backendHandle, overlayColor, skyboxColor, uiPixels, uiWidth, uiHeight, useStagedUiUpload,
			sceneTestTriangleEnabled, forceClearOverlayColor,
			nativeDepthTestEnabled, nativeAlphaPassEnabled, nativeUiKeyBlackCompositeEnabled,
			nativeHardwareRayTracingEnabled,
			sceneCameraParams,
			sceneVertices, sceneVertexCount,
			sceneTextureAtlasPixels, sceneTextureSliceCount, sceneTextureAtlasVersion);
	}

	@Override
	public double getPresentFps()
	{
		if (backendHandle == 0L)
		{
			return 0d;
		}

		return MetalBridge.getPresentFps(backendHandle);
	}

	@Override
	public double getPresentFrameMs()
	{
		if (backendHandle == 0L)
		{
			return 0d;
		}

		return MetalBridge.getPresentFrameMs(backendHandle);
	}

	@Override
	public double getNativeFrameMs()
	{
		if (backendHandle == 0L)
		{
			return 0d;
		}

		return MetalBridge.getNativeFrameMs(backendHandle);
	}

	@Override
	public double getNativeSceneMs()
	{
		if (backendHandle == 0L)
		{
			return 0d;
		}

		return MetalBridge.getNativeSceneMs(backendHandle);
	}

	@Override
	public double getNativeUiUploadMs()
	{
		if (backendHandle == 0L)
		{
			return 0d;
		}

		return MetalBridge.getNativeUiUploadMs(backendHandle);
	}

	@Override
	public double getNativeUiDrawMs()
	{
		if (backendHandle == 0L)
		{
			return 0d;
		}

		return MetalBridge.getNativeUiDrawMs(backendHandle);
	}

	@Override
	public void destroy()
	{
		if (backendHandle == 0L)
		{
			return;
		}

		try
		{
			MetalBridge.destroy(backendHandle);
		}
		catch (RuntimeException ex)
		{
			log.warn("Failed to destroy Metal backend", ex);
		}
		finally
		{
			backendHandle = 0L;
		}
	}

	private static boolean isCanvasReadyForNativeInit(Canvas canvas)
	{
		return canvas != null
			&& canvas.isDisplayable()
			&& canvas.isShowing()
			&& canvas.getWidth() > 0
			&& canvas.getHeight() > 0;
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
}
