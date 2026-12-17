package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.client.ServerIdentity;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurationNode;

/**
 * Brings the stored YAML tree in line with the root's keys. The synced tree is rebuilt in declaration order, so stale
 * keys drop out and new keys land in place. Values the admin set are copied as they are; comments always come from the
 * code, never from the file.
 */
final class ConfigSynchronizer {

	/**
	 * Fills {@code synced} with one node per entry. Present values are copied unchanged and absent ones take the default
	 * (or a new server ID).
	 *
	 * @param entries the keys of the section being synced
	 * @param defaults the section instance whose field values are the defaults
	 * @param existing the stored section, possibly virtual
	 * @param synced receives the rebuilt section
	 */
	static void copyEntries(List<ConfigEntry> entries, Object defaults, ConfigurationNode existing, CommentedConfigurationNode synced) {
		for (ConfigEntry entry : entries) {
			ConfigurationNode existingChild = existing.node(entry.key());
			CommentedConfigurationNode syncedChild = synced.node(entry.key());
			if (entry.isSection()) {
				Object sectionDefaults = ConfigSchema.valueOf(entry.field(), defaults);
				if (existingChild.isMap() || existingChild.isNull() || existingChild.virtual()) {
					copyEntries(ConfigSchema.entriesOf(entry.field().getType()), sectionDefaults, existingChild, syncedChild);
				} else {
					syncedChild.from(existingChild);
				}
			} else if (!existingChild.virtual() && (existingChild.isMap() || existingChild.isList())) {
				syncedChild.from(existingChild);
			} else {
				syncedChild.raw(leafValue(entry, defaults, existingChild));
			}
		}
	}

	/**
	 * Lists the stored keys that no entry claims, at any depth, so the admin can be told what was removed.
	 *
	 * @param entries the keys of the section being checked
	 * @param existing the stored section
	 * @param prefix the dotted path of the section, empty at the root
	 * @param removedPaths receives the dotted path of each stale key
	 */
	static void collectRemovedPaths(List<ConfigEntry> entries, ConfigurationNode existing, String prefix, List<String> removedPaths) {
		if (!existing.isMap()) {
			return;
		}
		for (Map.Entry<Object, ? extends ConfigurationNode> child : existing.childrenMap().entrySet()) {
			String name = String.valueOf(child.getKey());
			String path = prefix + name;
			ConfigEntry match = entries.stream().filter((entry) -> entry.key().equals(name)).findFirst().orElse(null);
			if (match == null) {
				removedPaths.add(path);
			} else if (match.isSection()) {
				collectRemovedPaths(ConfigSchema.entriesOf(match.field().getType()), child.getValue(), path + ".", removedPaths);
			}
		}
	}

	/**
	 * Maps the dotted path of every commented key to its comment, at any depth. The YAML writer does not emit node
	 * comments, so {@link #annotateComments(String, Map)} writes these back.
	 *
	 * @param entries the keys of the section
	 * @return the comment for each commented path
	 */
	static Map<String, String> commentsByPath(List<ConfigEntry> entries) {
		Map<String, String> commentsByPath = new HashMap<>();
		collectComments(entries, "", commentsByPath);
		return commentsByPath;
	}

	/**
	 * Writes each commented key's comment on the line above the key, at the key's indentation.
	 *
	 * @param rendered the YAML text from the writer, without comments
	 * @param commentsByPath the comment for each dotted path
	 * @return the text with the comments in place
	 */
	static String annotateComments(String rendered, Map<String, String> commentsByPath) {
		List<String> output = new ArrayList<>();
		List<Integer> indents = new ArrayList<>();
		List<String> keys = new ArrayList<>();
		for (String line : rendered.split("\n", -1)) {
			int indent = 0;
			while (indent < line.length() && line.charAt(indent) == ' ') {
				indent++;
			}
			int colon = line.indexOf(':', indent);
			if (line.isBlank() || line.charAt(indent) == '#' || colon < 0) {
				output.add(line);
				continue;
			}
			while (!indents.isEmpty() && indents.getLast() >= indent) {
				indents.removeLast();
				keys.removeLast();
			}
			keys.add(line.substring(indent, colon));
			indents.add(indent);
			String comment = commentsByPath.get(String.join(".", keys));
			if (comment != null) {
				output.add(" ".repeat(indent) + "# " + comment);
			}
			output.add(line);
		}
		return String.join("\n", output);
	}

	/**
	 * Puts one blank line before every top-level key after the first, above its comment block. The YAML writer emits
	 * none, and the file reads better with the sections apart.
	 *
	 * @param rendered the YAML text with its comments
	 * @return the text with a blank line between top-level sections
	 */
	static String separateTopLevelSections(String rendered) {
		String body = rendered.endsWith("\n") ? rendered.substring(0, rendered.length() - 1) : rendered;
		List<String> lines = new ArrayList<>(List.of(body.split("\n", -1)));
		List<Integer> blockStarts = new ArrayList<>();
		boolean seenTopLevelKey = false;
		for (int index = 0; index < lines.size(); index++) {
			if (!isTopLevelKey(lines.get(index))) {
				continue;
			}
			int blockStart = index;
			while (blockStart > 0 && lines.get(blockStart - 1).startsWith("#")) {
				blockStart--;
			}
			if (seenTopLevelKey) {
				blockStarts.add(blockStart);
			}
			seenTopLevelKey = true;
		}
		for (int insertIndex = blockStarts.size() - 1; insertIndex >= 0; insertIndex--) {
			lines.add(blockStarts.get(insertIndex), "");
		}
		return String.join("\n", lines) + "\n";
	}

	private static void collectComments(List<ConfigEntry> entries, String prefix, Map<String, String> commentsByPath) {
		for (ConfigEntry entry : entries) {
			String path = prefix + entry.key();
			if (!entry.comment().isEmpty()) {
				commentsByPath.put(path, entry.comment());
			}
			if (entry.isSection()) {
				collectComments(ConfigSchema.entriesOf(entry.field().getType()), path + ".", commentsByPath);
			}
		}
	}

	private static Object leafValue(ConfigEntry entry, Object defaults, ConfigurationNode existingChild) {
		if (existingChild.virtual()) {
			if (entry.field().isAnnotationPresent(GeneratedServerId.class)) {
				return ServerIdentity.generate().id().toString();
			}
			Object defaultValue = ConfigSchema.valueOf(entry.field(), defaults);
			return defaultValue instanceof Duration duration ? ConfigDurations.format(duration) : defaultValue;
		}
		// A blank line becomes empty text, not a missing key: the default would otherwise replace the admin's blank
		// value silently, and the value rule would not run.
		Object raw = existingChild.raw();
		return raw == null ? "" : raw;
	}

	private static boolean isTopLevelKey(String line) {
		return !line.isEmpty() && !Character.isWhitespace(line.charAt(0)) && line.charAt(0) != '#' && !line.startsWith("---");
	}
}
