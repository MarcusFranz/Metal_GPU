package com.marcusfranz.metalgpu.backend.metal;

import java.awt.Color;
import java.awt.Canvas;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.GraphicsConfiguration;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.AffineTransform;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

/**
 * Standalone AWT smoke harness for JAWT + CAMetalLayer attachment.
 * This bypasses RuneLite and lets us isolate whether core presentation works.
 */
public final class MetalBridgeSmokeMain
{
	private static volatile long backendHandle;
	private static volatile int lastWidthPixels = -1;
	private static volatile int lastHeightPixels = -1;
	private static volatile float lastScaleX = Float.NaN;
	private static volatile float lastScaleY = Float.NaN;
	private static long frameCounter;

	private MetalBridgeSmokeMain()
	{
	}

	public static void main(String[] args) throws Exception
	{
		if (!isAppleSilicon())
		{
			System.err.println("Metal smoke harness requires macOS arm64");
			return;
		}

		NativeLibraryLoader.loadOnce();
		AtomicBoolean running = new AtomicBoolean(true);

		SwingUtilities.invokeAndWait(() ->
		{
			JFrame frame = new JFrame("Metal Bridge Smoke");
			frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
			frame.getContentPane().setBackground(Color.BLACK);

			Canvas canvas = new Canvas()
			{
				@Override
				public void paint(Graphics g)
				{
					// no-op: native layer owns presentation during the smoke test
				}

				@Override
				public void update(Graphics g)
				{
					// no-op: avoid AWT background clears masking layer visibility
				}
			};
			canvas.setBackground(Color.BLACK);
			canvas.setIgnoreRepaint(true);
			canvas.setPreferredSize(new Dimension(1280, 720));
			frame.add(canvas);
			frame.pack();
			frame.setLocationRelativeTo(null);

			frame.addWindowListener(new WindowAdapter()
			{
				@Override
				public void windowClosed(WindowEvent e)
				{
					running.set(false);
					destroyBackend();
				}
			});

			canvas.addComponentListener(new ComponentAdapter()
			{
				@Override
				public void componentResized(ComponentEvent e)
				{
					if (backendHandle != 0L)
					{
						resizeIfNeeded(canvas, true);
					}
				}
			});

			Timer timer = new Timer(16, e ->
			{
				if (!running.get())
				{
					((Timer) e.getSource()).stop();
					return;
				}

				if (!canvas.isDisplayable() || !canvas.isShowing())
				{
					return;
				}

				if (backendHandle == 0L)
				{
					initializeBackend(canvas);
					return;
				}

				resizeIfNeeded(canvas, false);
				frameCounter++;
				int color = nextSolidColor(frameCounter);
					MetalBridge.clearPresent(backendHandle, color, color, null, 0, 0, false, false, true,
						true, true, true, false, null, null, 0, null, 0, 0);
			});
			timer.setRepeats(true);
			timer.start();

			frame.setVisible(true);
			System.out.println("Smoke harness started. You should see flashing solid colors.");
		});
	}

	private static void initializeBackend(Canvas canvas)
	{
		try
		{
			CanvasMetrics metrics = computeCanvasMetrics(canvas);
			backendHandle = MetalBridge.initialize(canvas, metrics.widthPixels, metrics.heightPixels, metrics.scaleX, metrics.scaleY);
			if (backendHandle == 0L)
			{
				System.err.println("MetalBridge.initialize returned null handle");
				return;
			}

			lastWidthPixels = metrics.widthPixels;
			lastHeightPixels = metrics.heightPixels;
			lastScaleX = metrics.scaleX;
			lastScaleY = metrics.scaleY;

			MetalBridge.configureInsets(backendHandle, 0, 0);
			System.out.printf("Initialized backend: %dx%d scale=%.2fx%.2f%n",
				lastWidthPixels, lastHeightPixels, lastScaleX, lastScaleY);
		}
		catch (Throwable t)
		{
			System.err.println("Failed to initialize backend");
			t.printStackTrace(System.err);
			destroyBackend();
		}
	}

	private static void resizeIfNeeded(Canvas canvas, boolean force)
	{
		CanvasMetrics metrics = computeCanvasMetrics(canvas);
		boolean changed = force
			|| metrics.widthPixels != lastWidthPixels
			|| metrics.heightPixels != lastHeightPixels
			|| Float.compare(metrics.scaleX, lastScaleX) != 0
			|| Float.compare(metrics.scaleY, lastScaleY) != 0;
		if (!changed || backendHandle == 0L)
		{
			return;
		}

		lastWidthPixels = metrics.widthPixels;
		lastHeightPixels = metrics.heightPixels;
		lastScaleX = metrics.scaleX;
		lastScaleY = metrics.scaleY;
		MetalBridge.resize(backendHandle, metrics.widthPixels, metrics.heightPixels, metrics.scaleX, metrics.scaleY);
	}

	private static void destroyBackend()
	{
		long handle = backendHandle;
		backendHandle = 0L;
		if (handle != 0L)
		{
			try
			{
				MetalBridge.destroy(handle);
			}
			catch (Throwable t)
			{
				t.printStackTrace(System.err);
			}
		}
	}

	private static int nextSolidColor(long frame)
	{
		int phase = (int) Math.floorMod(frame / 20L, 4L);
		switch (phase)
		{
			case 0:
				return 0xFFFF0000;
			case 1:
				return 0xFF00FF00;
			case 2:
				return 0xFF0000FF;
			default:
				return 0xFFFFFF00;
		}
	}

	private static CanvasMetrics computeCanvasMetrics(Canvas canvas)
	{
		int canvasWidth = Math.max(1, canvas.getWidth());
		int canvasHeight = Math.max(1, canvas.getHeight());
		float scaleX = 1f;
		float scaleY = 1f;
		GraphicsConfiguration configuration = canvas.getGraphicsConfiguration();
		if (configuration != null)
		{
			AffineTransform transform = configuration.getDefaultTransform();
			scaleX = (float) transform.getScaleX();
			scaleY = (float) transform.getScaleY();
		}

		int widthPixels = Math.max(1, Math.round(canvasWidth * scaleX));
		int heightPixels = Math.max(1, Math.round(canvasHeight * scaleY));
		return new CanvasMetrics(widthPixels, heightPixels, scaleX, scaleY);
	}

	private static boolean isAppleSilicon()
	{
		String osName = System.getProperty("os.name", "").toLowerCase();
		String arch = System.getProperty("os.arch", "").toLowerCase();
		return osName.contains("mac") && ("aarch64".equals(arch) || "arm64".equals(arch));
	}

	private static final class CanvasMetrics
	{
		private final int widthPixels;
		private final int heightPixels;
		private final float scaleX;
		private final float scaleY;

		private CanvasMetrics(int widthPixels, int heightPixels, float scaleX, float scaleY)
		{
			this.widthPixels = widthPixels;
			this.heightPixels = heightPixels;
			this.scaleX = scaleX;
			this.scaleY = scaleY;
		}
	}
}
