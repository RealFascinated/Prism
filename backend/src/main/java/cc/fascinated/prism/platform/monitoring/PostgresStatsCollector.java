package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import cc.fascinated.prism.platform.mail.MailTasks;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Reads the health of Prism's own Postgres database, the job queue and the outgoing mail as gauge events. Each group
 * of figures fails alone: a failing statement is logged and its figures are left out.
 */
@Component
public class PostgresStatsCollector {

	private static final Logger LOGGER = LoggerFactory.getLogger(PostgresStatsCollector.class);

	private final NamedParameterJdbcTemplate jdbcTemplate;

	public PostgresStatsCollector(NamedParameterJdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * Reads every figure.
	 *
	 * @param now the time written on every event
	 * @return the gauge events; figures that could not be read are missing
	 */
	public List<ValidatedEvent> collect(Instant now) {
		List<ValidatedEvent> events = new ArrayList<>();
		try {
			jdbcTemplate.queryForObject(InstanceQueries.POSTGRES_CONNECTIONS, Map.of(), (row, index) -> {
				GaugeEvents.add(events, "postgres_connections_active", now, row.getDouble("active"));
				GaugeEvents.add(events, "postgres_connections", now, row.getDouble("total"));
				return null;
			});
			jdbcTemplate.queryForObject(InstanceQueries.POSTGRES_SIZE, Map.of(), (row, index) -> {
				GaugeEvents.add(events, "postgres_database_bytes", now, row.getDouble("bytes"));
				return null;
			});
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read Postgres statistics", exception);
		}
		try {
			jdbcTemplate.queryForObject(InstanceQueries.JOBS, Map.of("mailTask", MailTasks.SEND_EMAIL.getTaskName()),
				(row, index) -> {
					GaugeEvents.add(events, "scheduler_executions_due", now, row.getDouble("due"));
					GaugeEvents.add(events, "scheduler_executions_running", now, row.getDouble("running"));
					GaugeEvents.add(events, "scheduler_executions_failed", now, row.getDouble("failed"));
					GaugeEvents.add(events, "scheduler_oldest_due_seconds", now, row.getDouble("oldest_due_seconds"));
					GaugeEvents.add(events, "mail_queued", now, row.getDouble("mail_queued"));
					GaugeEvents.add(events, "mail_retrying", now, row.getDouble("mail_retrying"));
					return null;
				});
		} catch (RuntimeException exception) {
			LOGGER.warn("Could not read the job queue", exception);
		}
		return events;
	}
}
