package cc.fascinated.prism.analytics.ingest.validation;

import java.util.Locale;

/**
 * The kinds of metric a client can report.
 */
public enum MetricKind {
	COUNTER,
	GAUGE,
	HISTOGRAM;

	/**
	 * Name used on the wire and in the {@code kind} column of {@code metric_series}.
	 *
	 * @return the lowercase name
	 */
	public String wireName() {
		return name().toLowerCase(Locale.ROOT);
	}

	/**
	 * Finds a kind by its wire name.
	 *
	 * @param wireName the lowercase name
	 * @return the kind, or {@code null} when the name is unknown
	 */
	public static MetricKind fromWireName(String wireName) {
		for (MetricKind kind : values()) {
			if (kind.wireName().equals(wireName)) {
				return kind;
			}
		}
		return null;
	}
}
