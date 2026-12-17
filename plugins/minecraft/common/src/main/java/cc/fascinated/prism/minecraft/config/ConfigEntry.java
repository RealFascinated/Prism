package cc.fascinated.prism.minecraft.config;

import java.lang.reflect.Field;

/**
 * One key of a section, found by reflection on its field.
 *
 * @param field the field that holds the value or the nested section
 * @param key the name written in the file
 * @param comment the comment written above the key, empty for none
 */
record ConfigEntry(Field field, String key, String comment) {

	/**
	 * Whether the field holds a nested section rather than a value.
	 *
	 * @return true for a section
	 */
	boolean isSection() {
		return field.getType().isAnnotationPresent(ConfigSection.class);
	}
}
