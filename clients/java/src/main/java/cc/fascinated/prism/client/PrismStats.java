package cc.fascinated.prism.client;

import java.time.Instant;

/**
 * A snapshot of what a {@link PrismClient} has done so far. The counters only grow and are read
 * one after another, so a snapshot taken while the client is busy can be a little inconsistent.
 *
 * @param queued points accepted by {@link PrismClient#queuePoint(Point)}
 * @param sent points the server accepted
 * @param dropped points that were not queued or were lost, every one also reported to the error listener
 * @param failedBatches batches given up on
 * @param retries retry attempts made for failed requests
 * @param queueDepth points waiting to be sent right now
 * @param lastErrorAt when the error listener was last called, or null if never
 */
public record PrismStats(long queued, long sent, long dropped, long failedBatches, long retries, int queueDepth, Instant lastErrorAt) {
}
