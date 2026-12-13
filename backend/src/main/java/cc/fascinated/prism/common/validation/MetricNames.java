package cc.fascinated.prism.common.validation;

import java.util.regex.Pattern;

/**
 * The metric name format shared by ingest and queries, so a name that can be stored can be queried. The format is
 * {@code [A-Za-z_][A-Za-z0-9_.]*}: unlike a property key it may contain dots, which a metric name reads as part of
 * itself rather than as a path.
 */
public final class MetricNames {

	private static final Pattern METRIC_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.]*");

	/**
	 * Checks a metric name against the shared format.
	 *
	 * @param name      the name to check
	 * @param maxLength longest accepted name in characters
	 * @return whether the name is valid
	 */
	public static boolean isValid(String name, int maxLength) {
		return name != null && name.length() <= maxLength && METRIC_NAME.matcher(name).matches();
	}
}
