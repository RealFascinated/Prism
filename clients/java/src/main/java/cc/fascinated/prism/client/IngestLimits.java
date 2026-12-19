package cc.fascinated.prism.client;

/** Payload limits of the ingest contract and the server registration, checked on the client so mistakes surface at the call site. */
final class IngestLimits {

	static final int MAX_EVENTS_PER_BATCH = 500;
	static final int MAX_REQUEST_BYTES = 1_048_576;
	static final int MAX_PROPERTIES_PER_EVENT = 64;
	static final int MAX_NAME_LENGTH = 128;
	static final int MAX_PROPERTY_KEY_LENGTH = 128;
	static final int MAX_STRING_VALUE_LENGTH = 1024;
	static final int MAX_ACTOR_ID_LENGTH = 1024;

	static final int MAX_METRIC_LABELS = 16;
	static final int MAX_LABEL_KEY_LENGTH = 128;
	static final int MAX_LABEL_VALUE_LENGTH = 256;
	static final int MAX_HISTOGRAM_BUCKETS = 512;
	static final long MAX_METRIC_WINDOW_MILLIS = 3_600_000L;
	static final int MAX_SERIES_PER_PROJECT = 20_000;
	static final String OVERFLOW_LABEL_KEY = "__overflow__";

	static final int MAX_SERVER_NAME_LENGTH = 64;
	static final int MAX_SERVER_SOFTWARE_LENGTH = 32;
	static final int MAX_PLUGIN_VERSION_LENGTH = 64;
	static final int MAX_GAME_VERSION_LENGTH = 32;
	static final int MAX_PROXY_BACKEND_LENGTH = 64;
}
