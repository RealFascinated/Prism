package cc.fascinated.prism.analytics.ingest.commit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How concurrent ingest requests are grouped into shared ClickHouse inserts, bound from {@code prism.ingest.commit}.
 * A group is written when it reaches one of the three size limits or when its oldest request has waited
 * {@code linger}. The size limits are soft: a group may exceed one by the request that crossed it.
 *
 * @param maxRows      rows of one table at which a group is written
 * @param maxBytes     encoded bytes of one table at which a group is written
 * @param maxRequests  requests at which a group is written; also keeps the ledger lookup small
 * @param linger       longest a request waits for others to join its group, the latency every request pays
 * @param queueBytes   encoded bytes that may wait for a write; a request that cannot fit within {@code queueTimeout}
 *                     is refused with 503 {@code server_busy}
 * @param queueTimeout longest a request waits for room in the queue
 * @param committers   groups written at the same time
 * @param drainTimeout longest shutdown waits for the queued requests to be written
 */
@ConfigurationProperties("prism.ingest.commit")
public record IngestCommitProperties(
	@DefaultValue("10000") int maxRows,
	@DefaultValue("10485760") int maxBytes,
	@DefaultValue("1000") int maxRequests,
	@DefaultValue("250ms") Duration linger,
	@DefaultValue("67108864") int queueBytes,
	@DefaultValue("2s") Duration queueTimeout,
	@DefaultValue("2") int committers,
	@DefaultValue("20s") Duration drainTimeout) {
}
