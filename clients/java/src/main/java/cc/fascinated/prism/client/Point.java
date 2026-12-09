package cc.fascinated.prism.client;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * One data point to record, such as a measurement or something that happened.
 *
 * <p>The values are validated against the server limits when the point is created, so a bad point
 * fails at the call site instead of being rejected silently later. The time of the point is taken
 * when it is queued.
 *
 * @param name what the point is about, for example {@code page_view}; not blank, at most 128 characters
 * @param value optional number attached to the point, or null
 * @param properties extra details; keys use letters, digits and underscores and do not start with a
 * digit, values are strings (up to 1024 characters), finite numbers or booleans; at most 64 entries
 * @param actorId optional id of the user, device or service behind the point, or null
 */
public record Point(String name, Double value, Map<String, Object> properties, String actorId) {

	private static final Pattern PROPERTY_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

	/**
	 * Creates a point with a name only.
	 *
	 * @param name what the point is about
	 */
	public Point(String name) {
		this(name, null, Map.of(), null);
	}

	/**
	 * Creates a point with a name and a number.
	 *
	 * @param name what the point is about
	 * @param value the number attached to the point
	 */
	public Point(String name, double value) {
		this(name, value, Map.of(), null);
	}

	/**
	 * Creates a point with a name, a number and extra details.
	 *
	 * @param name what the point is about
	 * @param value the number attached to the point
	 * @param properties extra details, see {@link Point}
	 */
	public Point(String name, double value, Map<String, Object> properties) {
		this(name, value, properties, null);
	}

	/**
	 * Validates and copies the arguments.
	 *
	 * @throws IllegalArgumentException when a value breaks the limits described on {@link Point}
	 */
	public Point {
		if (name == null || name.isBlank()) {
			throw new IllegalArgumentException("name must not be blank");
		}
		if (name.length() > IngestLimits.MAX_NAME_LENGTH) {
			throw new IllegalArgumentException("name must be at most " + IngestLimits.MAX_NAME_LENGTH + " characters");
		}
		if (value != null && !Double.isFinite(value)) {
			throw new IllegalArgumentException("value must be a finite number");
		}
		properties = copyProperties(properties);
	}

	/**
	 * Creates a point from untrusted or dynamic data without ever throwing for the value or the
	 * properties. Use the constructors instead when a bad point should be a programmer error.
	 *
	 * <p>What is changed so the point fits the limits:
	 * <ul>
	 * <li>a value that is not a finite number becomes null;</li>
	 * <li>property strings longer than 1024 characters are cut to 1024;</li>
	 * <li>a property is dropped when its key is null, longer than 128 characters or not letters,
	 * digits and underscores (not starting with a digit), or when its value is null, not a string,
	 * number or boolean, or a number that is not finite;</li>
	 * <li>once 64 properties are kept, the remaining ones are dropped, in the iteration order of the map.</li>
	 * </ul>
	 *
	 * @param name what the point is about
	 * @param value the number attached to the point, or null
	 * @param properties extra details, or null
	 * @return the point
	 * @throws IllegalArgumentException when the name is blank or longer than 128 characters, since the point is meaningless without one
	 */
	public static Point lenient(String name, Double value, Map<String, Object> properties) {
		Double finiteValue = value != null && Double.isFinite(value) ? value : null;
		return new Point(name, finiteValue, lenientProperties(properties), null);
	}

	/**
	 * Returns a copy of this point with an actor id.
	 *
	 * @param actorId id of the user, device or service behind the point
	 * @return the new point
	 */
	public Point withActorId(String actorId) {
		return new Point(name, value, properties, actorId);
	}

	private static Map<String, Object> lenientProperties(Map<String, Object> properties) {
		if (properties == null || properties.isEmpty()) {
			return Map.of();
		}
		Map<String, Object> kept = new LinkedHashMap<>();
		for (Map.Entry<String, Object> entry : properties.entrySet()) {
			if (kept.size() >= IngestLimits.MAX_PROPERTIES_PER_EVENT) {
				break;
			}
			String key = entry.getKey();
			Object propertyValue = entry.getValue();
			if (!isValidKey(key)) {
				continue;
			}
			if (propertyValue instanceof String text) {
				kept.put(key, truncate(text));
			} else if (propertyValue instanceof Number number ? Double.isFinite(number.doubleValue()) : propertyValue instanceof Boolean) {
				kept.put(key, propertyValue);
			}
		}
		return Collections.unmodifiableMap(kept);
	}

	private static String truncate(String text) {
		if (text.length() <= IngestLimits.MAX_STRING_VALUE_LENGTH) {
			return text;
		}
		int end = IngestLimits.MAX_STRING_VALUE_LENGTH;
		if (Character.isHighSurrogate(text.charAt(end - 1))) {
			end--;
		}
		return text.substring(0, end);
	}

	private static boolean isValidKey(String key) {
		return key != null && key.length() <= IngestLimits.MAX_PROPERTY_KEY_LENGTH && PROPERTY_KEY.matcher(key).matches();
	}

	static Map<String, Object> copyProperties(Map<String, Object> properties) {
		if (properties == null || properties.isEmpty()) {
			return Map.of();
		}
		if (properties.size() > IngestLimits.MAX_PROPERTIES_PER_EVENT) {
			throw new IllegalArgumentException("a point can have at most " + IngestLimits.MAX_PROPERTIES_PER_EVENT + " properties");
		}
		Map<String, Object> copy = new LinkedHashMap<>();
		for (Map.Entry<String, Object> entry : properties.entrySet()) {
			String key = entry.getKey();
			if (!isValidKey(key)) {
				throw new IllegalArgumentException("invalid property key '" + key + "': use letters, digits and underscores, not starting with a digit, at most "
					+ IngestLimits.MAX_PROPERTY_KEY_LENGTH + " characters");
			}
			validatePropertyValue(key, entry.getValue());
			copy.put(key, entry.getValue());
		}
		return Collections.unmodifiableMap(copy);
	}

	private static void validatePropertyValue(String key, Object propertyValue) {
		if (propertyValue instanceof String text) {
			if (text.length() > IngestLimits.MAX_STRING_VALUE_LENGTH) {
				throw new IllegalArgumentException("property '" + key + "' is longer than " + IngestLimits.MAX_STRING_VALUE_LENGTH + " characters");
			}
		} else if (propertyValue instanceof Number number) {
			if (!Double.isFinite(number.doubleValue())) {
				throw new IllegalArgumentException("property '" + key + "' must be a finite number");
			}
		} else if (!(propertyValue instanceof Boolean)) {
			throw new IllegalArgumentException("property '" + key + "' must be a string, number or boolean");
		}
	}
}
