package cc.fascinated.prism.common.metrics;

/**
 * Names of the meters Prism registers itself, shared by the code that counts them and by the meter specs that
 * publish them as dashboard events.
 */
public final class MeterNames {

	public static final String INGEST_EVENTS = "prism.ingest.events";
	public static final String INGEST_REJECTED = "prism.ingest.rejected";
	public static final String INGEST_BATCHES_REJECTED = "prism.ingest.batches.rejected";
	public static final String INGEST_METRICS_REJECTED = "prism.ingest.metrics.rejected";
	public static final String INGEST_BYTES = "prism.ingest.bytes";
	public static final String INGEST_BATCHES = "prism.ingest.batches";
	public static final String CLICKHOUSE_OPERATIONS = "prism.clickhouse.operations";
	public static final String AUTH_LOGINS = "prism.auth.logins";
	public static final String QUERY_SLOW_DROPPED = "prism.query.slow.dropped";
	public static final String MAIL_DELIVERIES = "prism.mail.deliveries";
}
