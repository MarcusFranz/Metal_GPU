package com.marcusfranz.metalgpu.backend;

import com.marcusfranz.metalgpu.backend.metal.MetalRenderBackend;
import com.marcusfranz.metalgpu.backend.noop.NoopRenderBackend;

public final class RenderBackendFactory
{
	private RenderBackendFactory()
	{
	}

	public static BackendType detectPreferredType()
	{
		String osName = System.getProperty("os.name", "");
		String arch = System.getProperty("os.arch", "");
		boolean isMac = osName.toLowerCase().contains("mac");
		boolean isArm64 = "aarch64".equals(arch) || "arm64".equals(arch);

		if (isMac && isArm64)
		{
			return BackendType.METAL_APPLE_SILICON;
		}

		return BackendType.NOOP;
	}

	public static RenderBackend create(BackendType type)
	{
		switch (type)
		{
			case METAL_APPLE_SILICON:
				return new MetalRenderBackend();
			case NOOP:
			default:
				return new NoopRenderBackend();
		}
	}
}

