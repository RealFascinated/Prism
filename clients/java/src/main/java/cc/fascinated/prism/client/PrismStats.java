package cc.fascinated.prism.client;

import java.time.Instant;

/**
 * A summary of what a {@link PrismClient} has done so far, for logs and dashboards of the client itself. The counters
 * only grow and are read one after another, so a snapshot taken while the client is busy can be a little inconsistent.
 * {@link PrismClient#deliveryStats()} has the same figures split into events and metric points.
 *
 * @param queued points accepted by {@link PrismClient#queuePoint(Point)} and metric points collected
 * @param sent points the server accepted
 * @param dropped points lost: refused locally, abandoned when the client closed, or rejected by the server
 * @param failedBatches batches given up on
 * @param retries item reattempts made for requests that failed temporarily
 * @param queueDepth points waiting to be sent right now
 * @param lastErrorAt when the error listener was last called, or null if never
 */
public record PrismStats(long queued, long sent, long dropped, long failedBatches, long retries, int queueDepth, Instant lastErrorAt) {
}
