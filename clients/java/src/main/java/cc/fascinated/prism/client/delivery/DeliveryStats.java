package cc.fascinated.prism.client.delivery;

import java.time.Instant;

/**
 * An immutable snapshot of delivery. Each count is kept per events and metric points; the counters are read one after
 * another, so a snapshot taken while the client is busy can be a little inconsistent.
 *
 * @param enqueued points accepted into the queue
 * @param queued points waiting to be sent
 * @param inFlight points in the request being sent now
 * @param sent points the server accepted
 * @param failed points the server rejected or that were given up on after retries
 * @param retries reattempts of points in requests that failed temporarily
 * @param dropped points refused locally (queue full, client closed, invalid) or abandoned when the client closed
 * @param serverOverflow metric label sets the server merged into an overflow series
 * @param lastSuccessAt when the server last accepted a batch, or null if never
 * @param lastErrorAt when the last problem was seen, or null if never
 * @param lastError the last problem seen, or null if never
 * @param apiVersion version of the ingest API the client talks to
 */
public record DeliveryStats(
	DeliveryCounts enqueued,
	DeliveryCounts queued,
	DeliveryCounts inFlight,
	DeliveryCounts sent,
	DeliveryCounts failed,
	DeliveryCounts retries,
	DeliveryCounts dropped,
	long serverOverflow,
	Instant lastSuccessAt,
	Instant lastErrorAt,
	DeliveryError lastError,
	String apiVersion) {
}
