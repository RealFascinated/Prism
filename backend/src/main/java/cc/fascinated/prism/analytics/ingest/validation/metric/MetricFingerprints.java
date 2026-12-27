package cc.fascinated.prism.analytics.ingest.validation.metric;

import cc.fascinated.prism.common.security.crypto.HashUtils;
import java.nio.ByteBuffer;
import java.util.Map;
import java.util.SortedMap;

/**
 * Identifies a metric series by a 64-bit hash of its name and label set, so a series is addressed by one number in
 * the sample tables.
 */
public final class MetricFingerprints {

	/**
	 * Hashes a series. The hash depends only on the name and the label pairs, never on the order the client sent them,
	 * and is stable across restarts and versions because stored rows refer to it.
	 *
	 * @param metric the metric name
	 * @param labels the labels sorted by key
	 * @return the first 8 bytes of the SHA-256 of the canonical form, as a signed long; read it as unsigned
	 */
	public static long of(String metric, SortedMap<String, String> labels) {
		StringBuilder canonical = new StringBuilder(metric).append('\n');
		for (Map.Entry<String, String> label : labels.entrySet()) {
			canonical.append(label.getKey()).append('=').append(label.getValue().length()).append(':')
				.append(label.getValue()).append('\n');
		}
		return ByteBuffer.wrap(HashUtils.sha256(canonical.toString())).getLong();
	}
}
