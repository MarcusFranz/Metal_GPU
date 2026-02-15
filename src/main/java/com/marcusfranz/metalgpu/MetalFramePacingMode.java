package com.marcusfranz.metalgpu;

public enum MetalFramePacingMode
{
	FOLLOW_DISPLAY("Follow display"),
	UNCAPPED("Uncapped");

	private final String label;

	MetalFramePacingMode(String label)
	{
		this.label = label;
	}

	@Override
	public String toString()
	{
		return label;
	}
}
