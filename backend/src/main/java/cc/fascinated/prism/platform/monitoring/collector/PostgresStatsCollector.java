package cc.fascinated.prism.platform.monitoring.collector;

import cc.fascinated.prism.platform.mail.MailTasks;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Reads the health of Prism's own Postgres database, the job queue and the outgoing mail as gauges. Each group
 * of figures fails alone: a failing statement is logged as an error, its figures are left out and a {@code monitoring_read_failures}
 * counter point labelled with the group is published.
 */
@Component
public class PostgresStatsCollector implements PointCollector {

	private static final Logger LOGGER = LoggerFactory.getLogger(PostgresStatsCollector.class);

	private final NamedParameterJdbcTemplate jdbcTemplate;

	public PostgresStatsCollector(NamedParameterJdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	/**
	 * Reads every figure; figures that could not be read are left out.
	 *
	 * @param points the batch to add the gauges to
	 */
	@Override
	public void collect(MetricPoints points) {
		try {
			jdbcTemplate.queryForObject(InstanceQueries.POSTGRES_CONNECTIONS, Map.of(), (row, index) -> {
				points.gauge("postgres_connections_active", row.getDouble("active"));
				points.gauge("postgres_connections", row.getDouble("total"));
				return null;
			});
			jdbcTemplate.queryForObject(InstanceQueries.POSTGRES_SIZE, Map.of(), (row, index) -> {
				points.gauge("postgres_database_bytes", row.getDouble("bytes"));
				return null;
			});
		} catch (RuntimeException exception) {
			LOGGER.error("Could not read Postgres statistics", exception);
			points.readFailed("postgres statistics");
		}
		try {
			jdbcTemplate.queryForObject(InstanceQueries.JOBS, Map.of("mailTask", MailTasks.SEND_EMAIL.getTaskName()),
				(row, index) -> {
					points.gauge("scheduler_executions_due", row.getDouble("due"));
					points.gauge("scheduler_executions_running", row.getDouble("running"));
					points.gauge("scheduler_executions_failed", row.getDouble("failed"));
					points.gauge("scheduler_oldest_due_seconds", row.getDouble("oldest_due_seconds"));
					points.gauge("mail_queued", row.getDouble("mail_queued"));
					points.gauge("mail_retrying", row.getDouble("mail_retrying"));
					return null;
				});
		} catch (RuntimeException exception) {
			LOGGER.error("Could not read the job queue", exception);
			points.readFailed("job queue");
		}
	}
}
