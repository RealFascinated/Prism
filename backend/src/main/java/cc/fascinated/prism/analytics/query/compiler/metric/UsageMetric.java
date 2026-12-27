package cc.fascinated.prism.analytics.query.compiler.metric;

import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;

/**
 * A daily counter of a project's ingest usage. The wire name is also the {@code project_usage} column it reads.
 */
public enum UsageMetric implements WireNamed {

	EVENTS("events"),
	RAW_BYTES("raw_bytes"),
	BATCHES("batches"),
	REJECTED_EVENTS("rejected_events");

	private final String wireName;

	UsageMetric(String wireName) {
		this.wireName = wireName;
	}

	@Override
	public String wireName() {
		return wireName;
	}
}
