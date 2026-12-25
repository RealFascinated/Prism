package cc.fascinated.prism.minecraft.config;

import java.util.Objects;

/**
 * Compares config sections by their stored values. Reflection reads the same keys the file stores, so a key added to a
 * section is compared without another edit; a hand-written equals that missed it would skip the reconnect it should trigger.
 */
public final class ConfigSections {

	/**
	 * Tells whether two sections hold the same stored values. Subclass fields are compared too, and nested sections are
	 * compared the same way.
	 *
	 * @param previous the earlier section, or null
	 * @param next the later section, or null
	 * @return true when both are null, or both are the same class with equal values for every key
	 */
	public static boolean sameValues(Object previous, Object next) {
		if (previous == null || next == null) {
			return previous == next;
		}
		if (previous.getClass() != next.getClass()) {
			return false;
		}
		for (ConfigEntry entry : ConfigSchema.entriesOf(previous.getClass())) {
			Object previousValue = ConfigSchema.valueOf(entry.field(), previous);
			Object nextValue = ConfigSchema.valueOf(entry.field(), next);
			boolean same = entry.isSection() ? sameValues(previousValue, nextValue) : Objects.equals(previousValue, nextValue);
			if (!same) {
				return false;
			}
		}
		return true;
	}
}
