package com.marcusfranz.metalgpu;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class MetalGpuPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(MetalGpuPlugin.class);
		RuneLite.main(args);
	}
}
