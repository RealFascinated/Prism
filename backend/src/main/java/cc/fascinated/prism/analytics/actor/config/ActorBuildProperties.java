package cc.fascinated.prism.analytics.actor.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Timing of the actor build, bound from {@code prism.actor-build}. The receipt watermark trails the build time by the
 * flush allowance and the safety margin, so an event whose asynchronous insert is still in flight is never published
 * as absent.
 *
 * @param asyncFlushAllowance how long an asynchronous insert may take to become visible
 * @param safetyMargin extra time held back on top of the flush allowance
 * @param flushWindow the asynchronous flush window; receipts are re-read over two of these before the watermark
 * @param receiptPageSize rows per keyset page while scanning receipts
 * @param readerLifetime the longest a reader may keep one published revision pinned; a superseded version is kept at
 *                       least this long after it was written
 * @param maxHorizonSpan the most receipt watermark one publication advances over; a longer backlog is published over
 *                       several passes, and the rotating pass re-reads this span of older receipts per slot
 * @param enabled whether the recurring actor build task is registered and runs on the scheduler; the build service
 *                stays available for direct calls either way
 */
@ConfigurationProperties("prism.actor-build")
public record ActorBuildProperties(
	@DefaultValue("60s") Duration asyncFlushAllowance,
	@DefaultValue("5s") Duration safetyMargin,
	@DefaultValue("10s") Duration flushWindow,
	@DefaultValue("1000") int receiptPageSize,
	@DefaultValue("5m") Duration readerLifetime,
	@DefaultValue("1h") Duration maxHorizonSpan,
	@DefaultValue("true") boolean enabled) {
}
