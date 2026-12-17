package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.platform.PluginLog;
import cc.fascinated.prism.minecraft.status.PluginFault;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.serialize.SerializationException;
import org.spongepowered.configurate.yaml.NodeStyle;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

/**
 * Loads a config file into a typed root. Each load syncs the text with the root's keys: missing keys are inserted with
 * their defaults and comments, stale keys are removed, and the values the admin set are kept. The text is written back
 * only when it changed, and a new root is hydrated from the synced tree and validated.
 */
public final class PluginConfigEngine {

	private static final int INDENT = 2;

	/**
	 * Syncs the stored config with the root and returns the validated settings.
	 *
	 * @param rootType the root class; its field initial values are the defaults
	 * @param store where the config text lives
	 * @param log receives one info line listing the keys that were removed
	 * @param <T> the root type
	 * @return the validated root, or null with the faults when a value is invalid or the file cannot be read
	 */
	public static <T> ConfigLoad<T> load(Class<T> rootType, ConfigStore store, PluginLog log) {
		String storedText;
		try {
			storedText = store.readText();
		} catch (IOException readFailure) {
			return failure(PluginFault.Kind.PERSISTENCE_FAILED, null, "The config file cannot be read.");
		}

		YamlConfigurationLoader.Builder yaml = yamlBuilder();
		ConfigurationNode existing;
		try {
			existing = parse(yaml, storedText);
		} catch (ConfigurateException parseFailure) {
			return failure(PluginFault.Kind.INVALID_SETTING, null, "The config file is not valid: the YAML syntax is broken.");
		}

		List<ConfigEntry> entries = ConfigSchema.entriesOf(rootType);
		CommentedConfigurationNode synced = syncTree(rootType, entries, existing, log);
		String syncedText = render(yaml, synced, entries);

		T root = ConfigSchema.newInstance(rootType);
		List<PluginFault> valueFaults = new ArrayList<>();
		ConfigHydrator.hydrate(entries, root, synced, "", valueFaults);

		List<PluginFault> faults = new ArrayList<>(valueFaults);
		if (!syncedText.equals(storedText)) {
			writeText(store, syncedText, faults);
		}
		return new ConfigLoad<>(valueFaults.isEmpty() ? root : null, List.copyOf(faults));
	}

	/**
	 * Sets one value in the stored config and writes the file back, so an admin's change goes through the same sync and
	 * comment rules as a load. The value is not validated here; the caller reloads afterwards, which reports any problem.
	 *
	 * @param rootType the root class that declares the setting
	 * @param store where the config text lives
	 * @param log receives the same removed-keys line a load would write
	 * @param value the new text value
	 * @param path the config keys leading to the setting, such as {@code prism} and {@code api-key}
	 * @param <T> the root type
	 * @return the faults found while writing; empty when the file was saved
	 */
	public static <T> List<PluginFault> setSetting(Class<T> rootType, ConfigStore store, PluginLog log, String value, String... path) {
		String storedText;
		try {
			storedText = store.readText();
		} catch (IOException readFailure) {
			return List.of(new PluginFault(PluginFault.Kind.PERSISTENCE_FAILED, null, "The config file cannot be read."));
		}

		YamlConfigurationLoader.Builder yaml = yamlBuilder();
		ConfigurationNode existing;
		try {
			existing = parse(yaml, storedText);
		} catch (ConfigurateException parseFailure) {
			return List.of(new PluginFault(PluginFault.Kind.INVALID_SETTING, null, "The config file is not valid: the YAML syntax is broken."));
		}

		List<ConfigEntry> entries = ConfigSchema.entriesOf(rootType);
		CommentedConfigurationNode synced = syncTree(rootType, entries, existing, log);
		try {
			synced.node((Object[]) path).set(value);
		} catch (SerializationException setFailure) {
			throw new IllegalStateException("A text setting cannot fail to serialize.", setFailure);
		}
		List<PluginFault> faults = new ArrayList<>();
		writeText(store, render(yaml, synced, entries), faults);
		return List.copyOf(faults);
	}

	private static <T> CommentedConfigurationNode syncTree(Class<T> rootType, List<ConfigEntry> entries, ConfigurationNode existing, PluginLog log) {
		List<String> removedPaths = new ArrayList<>();
		ConfigSynchronizer.collectRemovedPaths(entries, existing, "", removedPaths);
		CommentedConfigurationNode synced = CommentedConfigurationNode.root();
		ConfigSynchronizer.copyEntries(entries, ConfigSchema.newInstance(rootType), existing, synced);
		if (!removedPaths.isEmpty()) {
			log.info("Removed config settings that are no longer used: " + String.join(", ", removedPaths) + ".");
		}
		return synced;
	}

	private static String render(YamlConfigurationLoader.Builder yaml, CommentedConfigurationNode synced, List<ConfigEntry> entries) {
		try {
			String rendered = yaml.buildAndSaveString(synced);
			return ConfigSynchronizer.separateTopLevelSections(
				ConfigSynchronizer.annotateComments(rendered, ConfigSynchronizer.commentsByPath(entries)));
		} catch (ConfigurateException saveFailure) {
			throw new IllegalStateException("The synced config cannot be written as YAML.", saveFailure);
		}
	}

	private static YamlConfigurationLoader.Builder yamlBuilder() {
		return YamlConfigurationLoader.builder().nodeStyle(NodeStyle.BLOCK).indent(INDENT);
	}

	private static ConfigurationNode parse(YamlConfigurationLoader.Builder yaml, String storedText) throws ConfigurateException {
		return yaml.buildAndLoadString(storedText == null ? "" : storedText);
	}

	private static void writeText(ConfigStore store, String text, List<PluginFault> faults) {
		try {
			store.writeText(text);
		} catch (IOException writeFailure) {
			faults.add(new PluginFault(PluginFault.Kind.PERSISTENCE_FAILED, null, "The config file could not be saved. Check that the file is writable."));
		}
	}

	private static <T> ConfigLoad<T> failure(PluginFault.Kind kind, String setting, String detail) {
		return new ConfigLoad<>(null, List.of(new PluginFault(kind, setting, detail)));
	}
}
