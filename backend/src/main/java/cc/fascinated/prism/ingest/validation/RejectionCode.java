package cc.fascinated.prism.ingest.validation;

public enum RejectionCode {
	INVALID_EVENT_NAME,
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
