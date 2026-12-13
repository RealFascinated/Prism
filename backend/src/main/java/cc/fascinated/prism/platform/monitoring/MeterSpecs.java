package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.common.metrics.MeterNames;
import java.util.List;

/**
 * The meters Prism publishes about itself. Every event name here is what the seeded "Prism" dashboard queries.
 */
final class MeterSpecs {

	static final List<MeterSpec> ALL = List.of(
		MeterSpec.gauge("jvm.memory.used", "jvm_memory_used", "area"),
		MeterSpec.gauge("jvm.memory.max", "jvm_memory_max", "area"),
		MeterSpec.timer("jvm.gc.pause", "jvm_gc_pause", "action"),
		MeterSpec.gauge("jvm.threads.live", "jvm_threads_live"),
		MeterSpec.gauge("jvm.threads.states", "jvm_threads_states", "state"),
		MeterSpec.gauge("process.cpu.usage", "process_cpu_usage"),
		MeterSpec.timer("http.server.requests", "http_server_requests", "method", "uri", "status"),
		MeterSpec.gauge("hikaricp.connections.active", "db_connections_active"),
		MeterSpec.gauge("hikaricp.connections.idle", "db_connections_idle"),
		MeterSpec.gauge("hikaricp.connections.pending", "db_connections_pending"),
		MeterSpec.timer("hikaricp.connections.acquire", "db_connection_acquire"),
		MeterSpec.counter("dbscheduler_task_completions", "scheduler_task_completions", "task", "result"),
		MeterSpec.timer("dbscheduler_task_duration", "scheduler_task_duration", "task"),
		MeterSpec.timer(MeterNames.CLICKHOUSE_OPERATIONS, "clickhouse_operations", "operation", "outcome"),
		MeterSpec.counter(MeterNames.INGEST_EVENTS, "ingest_events_accepted"),
		MeterSpec.counter(MeterNames.INGEST_REJECTED, "ingest_events_rejected", "code"),
		MeterSpec.counter(MeterNames.INGEST_BYTES, "ingest_bytes"),
		MeterSpec.counter(MeterNames.INGEST_BATCHES, "ingest_batches"),
		MeterSpec.counter(MeterNames.AUTH_LOGINS, "auth_logins", "outcome"),
		MeterSpec.counter(MeterNames.QUERY_SLOW_DROPPED, "query_slow_dropped"),
		MeterSpec.counter(MeterNames.MAIL_DELIVERIES, "mail_deliveries", "outcome"));
}
