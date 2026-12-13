package cc.fascinated.prism.support;

import java.time.LocalDate;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Inserts usage counters straight into {@code project_usage}, as an earlier flush would have left them.
 */
public final class UsageFixtures {

	/**
	 * Inserts one UTC day of counters for a project.
	 */
	public static void projectUsage(JdbcTemplate jdbcTemplate, UUID projectId, LocalDate day, long events, long rawBytes,
			long batches, long rejectedEvents) {
		jdbcTemplate.update("INSERT INTO project_usage (project_id, day, events, raw_bytes, batches, rejected_events) "
			+ "VALUES (?, ?, ?, ?, ?, ?)", projectId, day, events, rawBytes, batches, rejectedEvents);
	}
}
