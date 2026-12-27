package cc.fascinated.prism.platform.monitoring.collector;

import cc.fascinated.prism.common.metrics.MeterNames;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The meters Prism publishes about itself. Every metric name here is what the seeded "Prism" dashboard queries.
 */
public final class MeterSpecs {

	/**
	 * Converts nanoseconds of process CPU time into percent-seconds of this host's cores, so the rate per second of
	 * {@code process_cpu_percent} is the percent of the available CPU the process uses.
	 */
	private static final double PERCENT_PER_CPU_NANOSECOND = 100.0 / (1_000_000_000.0 * Runtime.getRuntime().availableProcessors());

	static final List<MeterSpec> ALL = List.of(
		MeterSpec.gauge("jvm.memory.used", "jvm_memory_used", "area"),
		MeterSpec.gauge("jvm.memory.max", "jvm_memory_max", "area").onlyWhere("area", "heap"),
		MeterSpec.timer("jvm.gc.pause", "jvm_gc_pause", "action"),
		MeterSpec.gauge("jvm.threads.live", "jvm_threads_live"),
		MeterSpec.gauge("jvm.threads.states", "jvm_threads_states", "state"),
		MeterSpec.counter("jvm.gc.memory.allocated", "jvm_gc_memory_allocated"),
		MeterSpec.counter("jvm.gc.memory.promoted", "jvm_gc_memory_promoted"),
		MeterSpec.counter("jvm.threads.started", "jvm_threads_started"),
		MeterSpec.gauge("jvm.threads.peak", "jvm_threads_peak"),
		MeterSpec.gauge("jvm.buffer.memory.used", "jvm_buffer_memory_used", "id"),
		MeterSpec.scaledCounter("process.cpu.time", "process_cpu_percent", PERCENT_PER_CPU_NANOSECOND),
		MeterSpec.gauge("system.cpu.usage", "system_cpu_usage"),
		MeterSpec.gauge("system.load.average.1m", "system_load_average_1m"),
		MeterSpec.gauge("process.uptime", "process_uptime"),
		MeterSpec.timer("http.server.requests", "http_server_requests", "method", "uri", "status"),
		MeterSpec.gauge("hikaricp.connections.active", "db_connections_active"),
		MeterSpec.gauge("hikaricp.connections.idle", "db_connections_idle"),
		MeterSpec.gauge("hikaricp.connections.pending", "db_connections_pending"),
		MeterSpec.gauge("hikaricp.connections.max", "db_connections_max"),
		MeterSpec.counter("hikaricp.connections.timeout", "db_connection_timeouts"),
		MeterSpec.timer("hikaricp.connections.acquire", "db_connection_acquire"),
		MeterSpec.timer("hikaricp.connections.usage", "db_connection_usage"),
		MeterSpec.timer("hikaricp.connections.creation", "db_connection_creation"),
		MeterSpec.counter("dbscheduler_task_completions", "scheduler_task_completions", "task", "result"),
		MeterSpec.timer("dbscheduler_task_duration", "scheduler_task_duration", "task"),
		MeterSpec.gauge("dbscheduler_task_last_run_timestamp_seconds", "scheduler_task_last_run_timestamp", "task"),
		MeterSpec.timer(MeterNames.CLICKHOUSE_OPERATIONS, "clickhouse_operations", "operation", "outcome"),
		MeterSpec.counter(MeterNames.INGEST_EVENTS, "ingest_events_accepted"),
		MeterSpec.counter(MeterNames.INGEST_REJECTED, "ingest_events_rejected", "code"),
		MeterSpec.counter(MeterNames.INGEST_METRICS_REJECTED, "ingest_metrics_rejected", "code"),
		MeterSpec.counter(MeterNames.INGEST_BATCHES_REJECTED, "ingest_batches_rejected", "code"),
		MeterSpec.counter(MeterNames.INGEST_BYTES, "ingest_bytes"),
		MeterSpec.counter(MeterNames.INGEST_BATCHES, "ingest_batches"),
		MeterSpec.counter(MeterNames.AUTH_LOGINS, "auth_logins", "outcome"),
		MeterSpec.counter(MeterNames.QUERY_SLOW_DROPPED, "query_slow_dropped"),
		MeterSpec.counter(MeterNames.MAIL_DELIVERIES, "mail_deliveries", "outcome"));

	/**
	 * Names of the timers that are published as histograms.
	 */
	public static final Set<String> TIMER_NAMES = ALL.stream().filter((spec) -> spec.kind() == MeterKind.TIMER)
		.map(MeterSpec::meterName).collect(Collectors.toUnmodifiableSet());
}
