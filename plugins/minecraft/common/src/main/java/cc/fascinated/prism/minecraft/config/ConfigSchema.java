package cc.fascinated.prism.minecraft.config;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reads config classes by reflection. A field that cannot be stored or bounded is a coding error, so it fails the load
 * with an exception rather than becoming a fault the admin could do nothing about.
 */
final class ConfigSchema {

	/**
	 * Lists the keys of a section class, superclass fields first and then each class's fields in declaration order.
	 *
	 * @param sectionType the section class
	 * @return the keys in file order
	 */
	static List<ConfigEntry> entriesOf(Class<?> sectionType) {
		List<Class<?>> hierarchy = new ArrayList<>();
		for (Class<?> current = sectionType; current != null && current != Object.class; current = current.getSuperclass()) {
			hierarchy.addFirst(current);
		}
		List<ConfigEntry> entries = new ArrayList<>();
		for (Class<?> type : hierarchy) {
			for (Field field : type.getDeclaredFields()) {
				if (!Modifier.isStatic(field.getModifiers()) && !field.isSynthetic()) {
					entries.add(entryOf(field));
				}
			}
		}
		return List.copyOf(entries);
	}

	/**
	 * Creates a root with its field initial values, which are the defaults.
	 *
	 * @param type the root class, which needs a no-argument constructor
	 * @param <T> the root type
	 * @return a new instance
	 */
	static <T> T newInstance(Class<T> type) {
		try {
			return type.getDeclaredConstructor().newInstance();
		} catch (ReflectiveOperationException constructionFailure) {
			throw new IllegalStateException("Cannot create config root " + type.getName(), constructionFailure);
		}
	}

	/**
	 * Reads a field's value from an instance.
	 *
	 * @param field the field
	 * @param instance the object that holds the field
	 * @return the field's value
	 */
	static Object valueOf(Field field, Object instance) {
		try {
			return field.get(instance);
		} catch (IllegalAccessException accessFailure) {
			throw new IllegalStateException("Cannot read config field " + field.getName(), accessFailure);
		}
	}

	/**
	 * Writes a field's value into an instance.
	 *
	 * @param field the field
	 * @param instance the object that holds the field
	 * @param value the value, already of the field's type
	 */
	static void set(Field field, Object instance, Object value) {
		try {
			field.set(instance, value);
		} catch (IllegalAccessException accessFailure) {
			throw new IllegalStateException("Cannot write config field " + field.getName(), accessFailure);
		}
	}

	private static ConfigEntry entryOf(Field field) {
		ConfigKey configKey = field.getAnnotation(ConfigKey.class);
		if (configKey == null) {
			throw new IllegalStateException(describe(field) + " needs @ConfigKey.");
		}
		checkType(field);
		field.setAccessible(true);
		String key = configKey.name().isEmpty() ? kebabCase(field.getName()) : configKey.name();
		return new ConfigEntry(field, key, configKey.comment());
	}

	private static void checkType(Field field) {
		Class<?> type = field.getType();
		boolean supported = type == String.class || type == boolean.class || type == int.class || type == Duration.class
			|| type.isAnnotationPresent(ConfigSection.class);
		if (!supported) {
			throw new IllegalStateException(describe(field) + " has a type the config cannot store.");
		}
		if (type == int.class && !field.isAnnotationPresent(IntRange.class)) {
			throw new IllegalStateException(describe(field) + " needs @IntRange.");
		}
		if (type == Duration.class && !field.isAnnotationPresent(DurationRange.class)) {
			throw new IllegalStateException(describe(field) + " needs @DurationRange.");
		}
	}

	private static String describe(Field field) {
		return "Config field " + field.getDeclaringClass().getName() + "." + field.getName();
	}

	private static String kebabCase(String fieldName) {
		return fieldName.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT);
	}
}
