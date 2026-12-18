package cc.fascinated.prism.analytics.clickhouse.rebuild;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Limits of the one-time {@code events} rebuild, bound from {@code prism.clickhouse.events-rebuild}.
 *
 * @param enabled whether the recurring rebuild task is registered and runs on the scheduler; the service stays usable
 *                when it is off
 * @param lag how far behind the clock the copy stays, which is longer than an accepted write can wait in the async
 *            insert buffer, so a row is flushed before the copy passes it
 * @param gateWait how long the ingest pause waits for requests that were already accepted; longer than the insert
 *                 timeout
 * @param sliceSpan the span of received time one copy statement moves
 * @param finalWindow the unfinished span below which the copy stops catching up and pauses ingest for the last rows
 * @param maxThreads threads one copy or comparison statement may use
 * @param maxMemoryBytes memory one copy or comparison statement may use before it spills or fails
 * @param maxActiveParts how many parts the new table may hold before the copy waits for merges
 * @param copyTimeout longest one copy statement may run
 */
@ConfigurationProperties("prism.clickhouse.events-rebuild")
public record EventsRebuildProperties(@DefaultValue("true") boolean enabled, @DefaultValue("70s") Duration lag, @DefaultValue("35s") Duration gateWait,
	@DefaultValue("1d") Duration sliceSpan, @DefaultValue("5m") Duration finalWindow, @DefaultValue("4") int maxThreads,
	@DefaultValue("3000000000") long maxMemoryBytes, @DefaultValue("300") int maxActiveParts,
	@DefaultValue("30m") Duration copyTimeout) {
}
