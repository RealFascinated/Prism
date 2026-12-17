package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.platform.PluginLog;
import cc.fascinated.prism.minecraft.status.PluginFault;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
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

		YamlConfigurationLoader.Builder yaml = YamlConfigurationLoader.builder().nodeStyle(NodeStyle.BLOCK).indent(INDENT);
		ConfigurationNode existing;
		try {
			existing = yaml.buildAndLoadString(storedText == null ? "" : storedText);
		} catch (ConfigurateException parseFailure) {
			return failure(PluginFault.Kind.INVALID_SETTING, null, "The config file is not valid: the YAML syntax is broken.");
		}

		List<ConfigEntry> entries = ConfigSchema.entriesOf(rootType);
		List<String> removedPaths = new ArrayList<>();
		ConfigSynchronizer.collectRemovedPaths(entries, existing, "", removedPaths);
		CommentedConfigurationNode synced = CommentedConfigurationNode.root();
		ConfigSynchronizer.copyEntries(entries, ConfigSchema.newInstance(rootType), existing, synced);
		if (!removedPaths.isEmpty()) {
			log.info("Removed config settings that are no longer used: " + String.join(", ", removedPaths) + ".");
		}

		String syncedText;
		try {
			String rendered = yaml.buildAndSaveString(synced);
			syncedText = ConfigSynchronizer.separateTopLevelSections(
				ConfigSynchronizer.annotateComments(rendered, ConfigSynchronizer.commentsByPath(entries)));
		} catch (ConfigurateException saveFailure) {
			throw new IllegalStateException("The synced config cannot be written as YAML.", saveFailure);
		}

		T root = ConfigSchema.newInstance(rootType);
		List<PluginFault> valueFaults = new ArrayList<>();
		ConfigHydrator.hydrate(entries, root, synced, "", valueFaults);

		List<PluginFault> faults = new ArrayList<>(valueFaults);
		if (!syncedText.equals(storedText)) {
			writeText(store, syncedText, faults);
		}
		return new ConfigLoad<>(valueFaults.isEmpty() ? root : null, List.copyOf(faults));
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
