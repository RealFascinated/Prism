package cc.fascinated.prism.minecraft.paper.collector;

import cc.fascinated.prism.client.collector.Collector;
import cc.fascinated.prism.client.collector.MetricSink;
import java.io.IOException;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Collectors;

/**
 * Publishes {@code minecraft.world_size_bytes} for each world folder. The walk runs on a collector worker and never
 * follows symbolic links, so it cannot leave a world folder or count a file twice. A world whose walk fails part way is
 * left out rather than published with a partial size, and a world folder nested in another world folder is skipped.
 */
final class WorldSizeCollector implements Collector<Map<String, Long>> {

	private static final String WORLD_SIZE = "minecraft.world_size_bytes";
	private static final String WORLD_LABEL = "world";

	private final WorldTally tally;

	/**
	 * Creates the collector.
	 *
	 * @param tally the counts the world listener keeps, which list the world folders
	 */
	WorldSizeCollector(WorldTally tally) {
		this.tally = tally;
	}

	@Override
	public CompletionStage<Map<String, Long>> collect() {
		return CompletableFuture.completedFuture(measure(firstWorlds(tally.worldFolders())));
	}

	/**
	 * Keeps the first {@link WorldCollector#MAX_WORLDS} worlds by name. The series budget only holds that many, so measuring
	 * more would walk folders whose gauges are dropped anyway.
	 *
	 * @param folders the folder of each loaded world
	 * @return the folders of the chosen worlds, sorted by name
	 */
	static Map<String, Path> firstWorlds(Map<String, Path> folders) {
		return new TreeMap<>(folders).entrySet().stream()
			.limit(WorldCollector.MAX_WORLDS)
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (first, second) -> first, TreeMap::new));
	}

	@Override
	public void publish(Map<String, Long> sizes, MetricSink sink) {
		for (Map.Entry<String, Long> entry : sizes.entrySet()) {
			sink.reading(WORLD_SIZE, Map.of(WORLD_LABEL, entry.getKey()), entry.getValue());
		}
	}

	/**
	 * Measures each world folder that can be measured completely.
	 *
	 * @param folders the folder of each world
	 * @return the size in bytes of each complete world, sorted by name
	 */
	static Map<String, Long> measure(Map<String, Path> folders) {
		Map<String, Path> roots = new TreeMap<>();
		for (Map.Entry<String, Path> folder : folders.entrySet()) {
			roots.put(folder.getKey(), folder.getValue().toAbsolutePath().normalize());
		}
		Set<Path> rootPaths = Set.copyOf(roots.values());
		Map<String, Long> sizes = new LinkedHashMap<>();
		for (Map.Entry<String, Path> root : roots.entrySet()) {
			Path folder = root.getValue();
			if (isNestedRoot(folder, rootPaths) || Files.isSymbolicLink(folder)) {
				continue;
			}
			sizeOf(folder, rootPaths).ifPresent((bytes) -> sizes.put(root.getKey(), bytes));
		}
		return sizes;
	}

	private static boolean isNestedRoot(Path folder, Set<Path> rootPaths) {
		return rootPaths.stream().anyMatch((other) -> !other.equals(folder) && folder.startsWith(other));
	}

	/**
	 * Adds up the regular files under a world folder. Symbolic links are not followed, and a nested world root is
	 * skipped because it is measured on its own.
	 *
	 * @param folder the world folder
	 * @param rootPaths every world folder, so a nested one can be skipped
	 * @return the total bytes, or empty when any part of the folder could not be read
	 */
	private static OptionalLong sizeOf(Path folder, Set<Path> rootPaths) {
		SizeVisitor visitor = new SizeVisitor(folder, rootPaths);
		try {
			Files.walkFileTree(folder, EnumSet.noneOf(FileVisitOption.class), Integer.MAX_VALUE, visitor);
		} catch (IOException walkFailure) {
			return OptionalLong.empty();
		}
		return visitor.complete ? OptionalLong.of(visitor.bytes) : OptionalLong.empty();
	}

	/** Counts the bytes of regular files and records whether any part of the walk failed. */
	private static final class SizeVisitor extends SimpleFileVisitor<Path> {

		private final Path start;
		private final Set<Path> rootPaths;
		private long bytes;
		private boolean complete = true;

		private SizeVisitor(Path start, Set<Path> rootPaths) {
			this.start = start;
			this.rootPaths = rootPaths;
		}

		@Override
		public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) {
			if (!directory.equals(start) && rootPaths.contains(directory)) {
				return FileVisitResult.SKIP_SUBTREE;
			}
			return FileVisitResult.CONTINUE;
		}

		@Override
		public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
			if (attributes.isRegularFile()) {
				bytes += attributes.size();
			}
			return FileVisitResult.CONTINUE;
		}

		@Override
		public FileVisitResult visitFileFailed(Path file, IOException failure) {
			complete = false;
			return FileVisitResult.CONTINUE;
		}

		@Override
		public FileVisitResult postVisitDirectory(Path directory, IOException failure) {
			if (failure != null) {
				complete = false;
			}
			return FileVisitResult.CONTINUE;
		}
	}
}
