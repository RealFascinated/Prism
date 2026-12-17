package cc.fascinated.prism.analytics.clickhouse.config;

import cc.fascinated.prism.common.metrics.MeterNames;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Component;

/**
 * Times the ClickHouse statements the application runs for requests and ingest, tagged by operation and outcome, so
 * Prism's own metrics show how long they take and how often they fail.
 */
@Component
public class ClickHouseMetrics {

	/** Reads that answer an API request. */
	public static final String QUERY = "query";

	/** Event inserts. */
	public static final String INSERT = "insert";

	private final MeterRegistry registry;

	public ClickHouseMetrics(MeterRegistry registry) {
		this.registry = registry;
	}

	/**
	 * Starts timing one statement.
	 *
	 * @return the running sample to hand to {@link #stop}
	 */
	public Timer.Sample start() {
		return Timer.start(registry);
	}

	/**
	 * Records how long a statement took.
	 *
	 * @param sample the sample from {@link #start}
	 * @param operation {@link #QUERY} or {@link #INSERT}
	 * @param success whether the statement succeeded
	 */
	public void stop(Timer.Sample sample, String operation, boolean success) {
		sample.stop(registry.timer(MeterNames.CLICKHOUSE_OPERATIONS, "operation", operation, "outcome",
			success ? "success" : "failure"));
	}
}
