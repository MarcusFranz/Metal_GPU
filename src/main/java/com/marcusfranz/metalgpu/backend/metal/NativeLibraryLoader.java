package com.marcusfranz.metalgpu.backend.metal;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class NativeLibraryLoader
{
	private static final Logger log = LoggerFactory.getLogger(NativeLibraryLoader.class);
	private static final String LIB_BASENAME = "runelite_metal";
	private static final String LIB_FILENAME = "librunelite_metal.dylib";
	private static volatile boolean loaded;
	private static volatile String loadedFrom;

	private NativeLibraryLoader()
	{
	}

	static void loadOnce() throws UnsatisfiedLinkError
	{
		if (loaded)
		{
			return;
		}

		synchronized (NativeLibraryLoader.class)
		{
			if (loaded)
			{
				return;
			}

			loadJawt();

			String explicitPath = trimToNull(System.getProperty("runelite.metal.native.path"));
			if (explicitPath != null)
			{
				Path explicit = Paths.get(explicitPath).toAbsolutePath().normalize();
				if (!Files.isRegularFile(explicit))
				{
					throw new UnsatisfiedLinkError("Configured runelite.metal.native.path does not exist: " + explicit);
				}

				System.load(explicit.toString());
				loaded = true;
				loadedFrom = explicit.toString();
				log.info("Loaded Metal native library from explicit path: {}", loadedFrom);
				return;
			}

			UnsatisfiedLinkError primaryError = null;
			try
			{
				System.loadLibrary(LIB_BASENAME);
				loaded = true;
				loadedFrom = LIB_BASENAME + " (java.library.path)";
				log.info("Loaded Metal native library from java.library.path");
				return;
			}
			catch (UnsatisfiedLinkError ex)
			{
				primaryError = ex;
			}

			List<Path> candidates = collectDevFallbackCandidates();
			for (Path candidate : candidates)
			{
				if (!Files.isRegularFile(candidate))
				{
					continue;
				}

				try
				{
					System.load(candidate.toString());
					loaded = true;
					loadedFrom = candidate.toString();
					log.info("Loaded Metal native library from fallback path: {}", loadedFrom);
					return;
				}
				catch (UnsatisfiedLinkError ex)
				{
					primaryError = ex;
					log.warn("Failed to load Metal native library candidate: {}", candidate, ex);
				}
			}

			StringBuilder message = new StringBuilder("Failed to load Metal native library");
			message.append(" (checked java.library.path and ").append(candidates.size()).append(" fallback path(s))");
			if (!candidates.isEmpty())
			{
				message.append(": ");
				for (int i = 0; i < candidates.size(); i++)
				{
					if (i > 0)
					{
						message.append(", ");
					}
					message.append(candidates.get(i));
				}
			}

			UnsatisfiedLinkError error = new UnsatisfiedLinkError(message.toString());
			if (primaryError != null)
			{
				error.initCause(primaryError);
			}
			throw error;
		}
	}

	private static void loadJawt()
	{
		try
		{
			System.loadLibrary("jawt");
		}
		catch (UnsatisfiedLinkError ex)
		{
			// Some environments preload jawt. If explicit loading fails here, native init will still fail later.
			log.debug("Unable to pre-load jawt via System.loadLibrary(\"jawt\")", ex);
		}
	}

	private static List<Path> collectDevFallbackCandidates()
	{
		Set<Path> candidates = new LinkedHashSet<>();
		Path userDir = toAbsolutePath(trimToNull(System.getProperty("user.dir")));
		if (userDir != null)
		{
			addLocalCandidates(candidates, userDir);
			Path cursor = userDir;
			for (int i = 0; i < 5 && cursor != null; i++)
			{
				addLocalCandidates(candidates, cursor);
				cursor = cursor.getParent();
			}
		}

		Path codeSourceDir = resolveCodeSourceDirectory();
		if (codeSourceDir != null)
		{
			addLocalCandidates(candidates, codeSourceDir);
			Path cursor = codeSourceDir;
			for (int i = 0; i < 5 && cursor != null; i++)
			{
				addLocalCandidates(candidates, cursor);
				cursor = cursor.getParent();
			}
		}

		return new ArrayList<>(candidates);
	}

	private static void addLocalCandidates(Set<Path> candidates, Path root)
	{
		if (root == null)
		{
			return;
		}

		candidates.add(root.resolve("native").resolve("src").resolve(LIB_FILENAME).toAbsolutePath().normalize());
		candidates.add(root.resolve("native").resolve(LIB_FILENAME).toAbsolutePath().normalize());
		candidates.add(root.resolve("build").resolve("native").resolve(LIB_FILENAME).toAbsolutePath().normalize());
		candidates.add(root.resolve(LIB_FILENAME).toAbsolutePath().normalize());
	}

	private static Path resolveCodeSourceDirectory()
	{
		try
		{
			CodeSource codeSource = NativeLibraryLoader.class.getProtectionDomain().getCodeSource();
			if (codeSource == null || codeSource.getLocation() == null)
			{
				return null;
			}

			URI uri = codeSource.getLocation().toURI();
			Path location = Paths.get(uri).toAbsolutePath().normalize();
			return Files.isDirectory(location) ? location : location.getParent();
		}
		catch (URISyntaxException | IllegalArgumentException ex)
		{
			log.debug("Unable to resolve code source for native library fallback search", ex);
			return null;
		}
	}

	private static Path toAbsolutePath(String value)
	{
		if (value == null || value.isEmpty())
		{
			return null;
		}

		try
		{
			return Paths.get(value).toAbsolutePath().normalize();
		}
		catch (IllegalArgumentException ex)
		{
			return null;
		}
	}

	private static String trimToNull(String value)
	{
		if (value == null)
		{
			return null;
		}

		String trimmed = value.trim();
		return trimmed.isEmpty() ? null : trimmed;
	}
}
