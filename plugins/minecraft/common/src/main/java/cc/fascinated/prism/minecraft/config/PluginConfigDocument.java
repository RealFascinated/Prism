package cc.fascinated.prism.minecraft.config;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.spongepowered.configurate.ConfigurateException;
import org.spongepowered.configurate.ConfigurationNode;
import org.spongepowered.configurate.yaml.YamlConfigurationLoader;

/**
 * The settings of a config.yml, parsed by Configurate. Every leaf is flattened to a dotted path, so the loader checks
 * each setting by name and finds an unknown option at any depth. Values are kept as text because the loader parses
 * each setting itself.
 */
final class PluginConfigDocument {

	static final String ID_PATH = "server.id";

	private final Map<String, String> values;

	private PluginConfigDocument(Map<String, String> values) {
		this.values = values;
	}

	/**
	 * Parses the YAML text of a config.yml. The error message never repeats the text, because the file holds the
	 * secret key.
	 *
	 * @param text the whole file
	 * @return the parsed document
	 * @throws IllegalArgumentException when the text is not valid YAML
	 */
	static PluginConfigDocument parse(String text) {
		ConfigurationNode root;
		try {
			root = YamlConfigurationLoader.builder().buildAndLoadString(text);
		} catch (ConfigurateException readFailure) {
			throw new IllegalArgumentException("the YAML syntax is broken", readFailure);
		}
		Map<String, String> values = new LinkedHashMap<>();
		for (Map.Entry<Object, ? extends ConfigurationNode> child : root.childrenMap().entrySet()) {
			collectLeaves(String.valueOf(child.getKey()), child.getValue(), values);
		}
		return new PluginConfigDocument(values);
	}

	/**
	 * Whether the file has a line for the setting, even when the line's value is blank.
	 *
	 * @param path the dotted path, for example {@code server.id}
	 * @return true when the line is present
	 */
	boolean has(String path) {
		return values.containsKey(path);
	}

	/**
	 * Returns the value of a setting.
	 *
	 * @param path the dotted path
	 * @return the value, empty when the line has no value, or null when the line is absent
	 */
	String value(String path) {
		return values.get(path);
	}

	/**
	 * Lists every setting line in the file.
	 *
	 * @return the dotted paths in file order
	 */
	Set<String> paths() {
		return values.keySet();
	}

	private static void collectLeaves(String path, ConfigurationNode node, Map<String, String> values) {
		if (node.isMap()) {
			for (Map.Entry<Object, ? extends ConfigurationNode> child : node.childrenMap().entrySet()) {
				collectLeaves(path + "." + child.getKey(), child.getValue(), values);
			}
			return;
		}
		Object raw = node.raw();
		values.put(path, raw == null ? "" : raw.toString());
	}
}
