package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.actor.service.ActorActivityNames;
import cc.fascinated.prism.analytics.actor.service.maintenance.ActorDayBackfillService;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Seeds a Minecraft project with one actor kind enabled and its rules published and built, so the actor answers can read
 * its snapshot. The answer tests share it instead of each carrying their own copy.
 */
public final class ActorKindFixtures {

	/**
	 * Creates a Minecraft project with the kind's rules published at revision 1, and its history and build marked complete
	 * up to the watermark.
	 *
	 * @param jdbcTemplate    writes the project and the kind row
	 * @param mapper          writes the rules as JSON
	 * @param packs           supplies the Minecraft preset the kind is copied from
	 * @param activityNames   publishes the kind's activity names
	 * @param kind            the actor kind to enable, which the preset must declare
	 * @param retentionDays   the project's retention
	 * @param history         the earliest day the kind's history is complete from
	 * @param watermark       the time the kind's receipt and build are complete up to
	 * @return the new project's id
	 */
	public static UUID seedKindProject(JdbcTemplate jdbcTemplate, ObjectMapper mapper, PackRegistry packs,
		ActorActivityNames activityNames, String kind, int retentionDays, Instant history, Instant watermark) {
		UUID project = ProjectFixtures.seedProject(jdbcTemplate, retentionDays, false);
		jdbcTemplate.update("UPDATE projects SET type = 'minecraft' WHERE id = ?", project);
		ActorRules rules = packs.require("minecraft").presets().get("minecraft");
		jdbcTemplate.update("""
			INSERT INTO actor_kinds (project_id, kind, rules, published_revision, history_from, receipt_until, built_at)
			VALUES (?, ?, CAST(? AS jsonb), 1, ?, ?, ?)
			""", project, kind, mapper.writeValueAsString(rules), Timestamp.from(history), Timestamp.from(watermark),
			Timestamp.from(watermark));
		activityNames.publish(project, kind, 1, rules);
		return project;
	}

	/**
	 * Backfills every activity month the retention covers, up to the watermark's day, so the answers see complete history.
	 *
	 * @param backfill      runs the backfill of one kind's month
	 * @param project       the project to backfill
	 * @param kind          the actor kind to backfill
	 * @param retentionDays the project's retention, which sets the first month
	 * @param watermark     the time the backfill is complete up to
	 */
	public static void backfillActivityMonths(ActorDayBackfillService backfill, UUID project, String kind,
		int retentionDays, Instant watermark) {
		LocalDate today = LocalDate.ofInstant(watermark, ZoneOffset.UTC);
		YearMonth lastMonth = YearMonth.from(today);
		for (YearMonth month = YearMonth.from(today.minusDays(retentionDays)); !month.isAfter(lastMonth);
			month = month.plusMonths(1)) {
			backfill.backfillUnit(project, kind, month, today);
		}
	}
}
