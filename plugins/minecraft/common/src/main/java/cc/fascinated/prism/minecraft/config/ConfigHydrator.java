package cc.fascinated.prism.minecraft.config;

import cc.fascinated.prism.minecraft.status.PluginFault;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.spongepowered.configurate.ConfigurationNode;

/**
 * Copies the synced YAML tree into a new root and checks each value against its annotations. A value that fails a
 * rule leaves a fault and the field keeps its default; the root is discarded when any fault is found.
 */
final class ConfigHydrator {

	private static final Pattern SERVER_ID_FORM = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

	/**
	 * Sets every value of a section from the synced tree, then runs its {@link ValidatedSection} hook.
	 *
	 * @param entries the keys of the section
	 * @param target the new section instance to fill
	 * @param node the synced section
	 * @param prefix the dotted path of the section, empty at the root
	 * @param faults receives one fault per value that breaks a rule
	 */
	static void hydrate(List<ConfigEntry> entries, Object target, ConfigurationNode node, String prefix, List<PluginFault> faults) {
		for (ConfigEntry entry : entries) {
			String path = prefix + entry.key();
			ConfigurationNode child = node.node(entry.key());
			if (entry.isSection()) {
				if (child.isMap()) {
					hydrate(ConfigSchema.entriesOf(entry.field().getType()), ConfigSchema.valueOf(entry.field(), target), child, path + ".", faults);
				} else {
					faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, path, "Use the settings listed under this line, not a single value."));
				}
			} else if (child.isMap() || child.isList()) {
				faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, path, "Use a single value on this line."));
			} else {
				Object raw = child.raw();
				hydrateValue(entry.field(), path, target, raw == null ? "" : String.valueOf(raw).strip(), faults);
			}
		}
		if (target instanceof ValidatedSection validatedSection) {
			validatedSection.validate(faults);
		}
	}

	private static void hydrateValue(Field field, String path, Object target, String text, List<PluginFault> faults) {
		Class<?> type = field.getType();
		if (type == String.class) {
			hydrateString(field, path, target, text, faults);
		} else if (type == boolean.class) {
			if (!"true".equals(text) && !"false".equals(text)) {
				faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, path, "Use true or false."));
				return;
			}
			ConfigSchema.set(field, target, Boolean.parseBoolean(text));
		} else if (type == int.class) {
			hydrateInt(field, path, target, text, faults);
		} else {
			hydrateDuration(field, path, target, text, faults);
		}
	}

	private static void hydrateString(Field field, String path, Object target, String text, List<PluginFault> faults) {
		Required required = field.getAnnotation(Required.class);
		if (required != null && text.isEmpty()) {
			faults.add(new PluginFault(PluginFault.Kind.MISSING_SETTING, path, required.message()));
			return;
		}
		if (field.isAnnotationPresent(GeneratedServerId.class) && !SERVER_ID_FORM.matcher(text).matches()) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SERVER_ID, path, "The server ID is malformed. Delete its line to get a new ID."));
			return;
		}
		ConfigSchema.set(field, target, text);
	}

	private static void hydrateInt(Field field, String path, Object target, String text, List<PluginFault> faults) {
		IntRange range = field.getAnnotation(IntRange.class);
		Integer number = parseIntegerOrNull(text);
		if (number == null || number < range.min() || number > range.max()) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, path, "Use a number from " + range.min() + " to " + range.max() + "."));
			return;
		}
		ConfigSchema.set(field, target, number);
	}

	private static void hydrateDuration(Field field, String path, Object target, String text, List<PluginFault> faults) {
		DurationRange range = field.getAnnotation(DurationRange.class);
		Duration minimum = ConfigDurations.parse(range.min()).orElseThrow();
		Duration maximum = ConfigDurations.parse(range.max()).orElseThrow();
		Optional<Duration> duration = ConfigDurations.parse(text);
		if (duration.isEmpty() || duration.get().compareTo(minimum) < 0 || duration.get().compareTo(maximum) > 0) {
			faults.add(new PluginFault(PluginFault.Kind.INVALID_SETTING, path,
				"Use a time from " + ConfigDurations.format(minimum) + " to " + ConfigDurations.format(maximum) + ", such as 1m."));
			return;
		}
		ConfigSchema.set(field, target, duration.get());
	}

	private static Integer parseIntegerOrNull(String text) {
		try {
			return Integer.parseInt(text);
		} catch (NumberFormatException notANumber) {
			return null;
		}
	}
}
