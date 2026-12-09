package cc.fascinated.prism.analytics.ingest.validation;

public enum RejectionCode {
	INVALID_EVENT,
	INVALID_EVENT_NAME,
	INVALID_ACTOR_ID,
	INVALID_TIMESTAMP,
	TIMESTAMP_OUT_OF_WINDOW,
	INVALID_VALUE,
	INVALID_PROPERTY_KEY,
	INVALID_PROPERTY_VALUE,
	TOO_MANY_PROPERTIES;

	public String wireName() {
		return name().toLowerCase(java.util.Locale.ROOT);
	}
}
