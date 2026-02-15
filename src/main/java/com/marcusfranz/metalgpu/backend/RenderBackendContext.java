package com.marcusfranz.metalgpu.backend;

import java.awt.Canvas;

public final class RenderBackendContext
{
	private final Canvas canvas;
	private final int widthPixels;
	private final int heightPixels;
	private final float scaleX;
	private final float scaleY;

	public RenderBackendContext(Canvas canvas, int widthPixels, int heightPixels, float scaleX, float scaleY)
	{
		this.canvas = canvas;
		this.widthPixels = widthPixels;
		this.heightPixels = heightPixels;
		this.scaleX = scaleX;
		this.scaleY = scaleY;
	}

	public Canvas canvas()
	{
		return canvas;
	}

	public int widthPixels()
	{
		return widthPixels;
	}

	public int heightPixels()
	{
		return heightPixels;
	}

	public float scaleX()
	{
		return scaleX;
	}

	public float scaleY()
	{
		return scaleY;
	}
}
