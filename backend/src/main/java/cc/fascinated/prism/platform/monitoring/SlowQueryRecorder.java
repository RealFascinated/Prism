package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.analytics.actor.model.ActorKindNames;
import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.common.metrics.MeterNames;
import cc.fascinated.prism.common.text.Strings;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;

/**
 * Collects the dashboard queries that ran longer than {@code prism.query.slow-threshold} as {@code query_slow} events,
 * for the metrics publisher to store in the internal project. Prism measures this itself because ClickHouse's own
 * query log is not available.
 * <p>
 * Recording never blocks or fails the query: it adds to a bounded in-memory queue. At most
 * {@code prism.query.slow-max-per-interval} queries are kept until the next publish; the rest only increase the
 * {@code query_slow_dropped} counter, so a storm of slow queries cannot flood the project.
 * <p>
 * Privacy: only the SQL template is stored, in which every request value (filter values, event names, ranges, limits)
 * is a named placeholder such as {@code {p0:String}}; the values themselves never leave the parameter map. The template
 * does contain the property names a query reads. The project id is stored so a slow query can be traced to a project.
 * Statements without a {@code projectId} parameter (Prism's own statistics) are not recorded.
 */
@Component
public class SlowQueryRecorder {

	static final String EVENT_NAME = "query_slow";
	static final int MAX_SQL_LENGTH = 1024;

	private final boolean enabled;
	private final Duration threshold;
	private final int maxPerInterval;
	private final Clock clock;
	private final Counter dropped;
	private final Queue<ValidatedEvent> pending = new ConcurrentLinkedQueue<>();
	private final AtomicInteger pendingCount = new AtomicInteger();

	public SlowQueryRecorder(QueryProperties queryProperties, MonitoringProperties monitoringProperties, Clock clock,
		MeterRegistry registry) {
		this.enabled = monitoringProperties.internal().enabled();
		this.threshold = queryProperties.slowThreshold();
		this.maxPerInterval = queryProperties.slowMaxPerInterval();
		this.clock = clock;
		this.dropped = registry.counter(MeterNames.QUERY_SLOW_DROPPED);
	}

	/**
	 * Notes a finished query when it was slow enough and the interval still has room.
	 *
	 * @param sql the SQL template that ran; values are in {@code parameters}, never in the text
	 * @param parameters the query parameters; only the project id and the time range are read, never stored as given
	 * @param elapsed how long ClickHouse took
	 */
	public void record(String sql, Map<String, Object> parameters, Duration elapsed) {
		if (!enabled || elapsed.compareTo(threshold) < 0 || !parameters.containsKey("projectId")) {
			return;
		}
		if (pendingCount.incrementAndGet() > maxPerInterval) {
			pendingCount.decrementAndGet();
			dropped.increment();
			return;
		}
		long durationMillis = elapsed.toMillis();
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("duration_ms", durationMillis);
		properties.put("project_id", String.valueOf(parameters.get("projectId")));
		if (parameters.get("from") instanceof Number from && parameters.get("to") instanceof Number to) {
			properties.put("range_seconds", to.longValue() - from.longValue());
		}
		properties.put("sql", Strings.truncate(sql, MAX_SQL_LENGTH));
		pending.add(new ValidatedEvent(EVENT_NAME, clock.instant(), (double) durationMillis, ActorKindNames.UNATTRIBUTED, "",
			properties));
	}

	/**
	 * Takes the queries recorded since the last call.
	 *
	 * @return the events, oldest first; empty when there were none
	 */
	public List<ValidatedEvent> drain() {
		List<ValidatedEvent> events = new ArrayList<>();
		ValidatedEvent event;
		while ((event = pending.poll()) != null) {
			events.add(event);
			pendingCount.decrementAndGet();
		}
		return events;
	}
}
