package cc.fascinated.prism.client;

/** Payload limits of the ingest contract, checked on the client so mistakes surface at the call site. */
final class IngestLimits {

	static final int MAX_EVENTS_PER_BATCH = 500;
	static final int MAX_PROPERTIES_PER_EVENT = 64;
	static final int MAX_NAME_LENGTH = 128;
	static final int MAX_PROPERTY_KEY_LENGTH = 128;
	static final int MAX_STRING_VALUE_LENGTH = 1024;

	static final int MAX_METRIC_LABELS = 16;
	static final int MAX_LABEL_KEY_LENGTH = 128;
	static final int MAX_LABEL_VALUE_LENGTH = 256;
	static final int MAX_HISTOGRAM_BUCKETS = 512;
	static final long MAX_METRIC_WINDOW_MILLIS = 3_600_000L;

	private IngestLimits() {
	}
}
