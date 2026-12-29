package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Seeds a project with one actor kind enabled. The kind answers nothing until {@link TestActorEngine#publish}
 * has built it from the events the test stored.
 */
public final class ActorKindFixtures {

	/**
	 * Creates a Minecraft project with the {@code player} kind of the Minecraft preset enabled.
	 *
	 * @param jdbcTemplate  writes the project and the kind row
	 * @param mapper        writes the rules as JSON
	 * @param packs         supplies the preset the kind is copied from
	 * @param retentionDays the project's retention
	 * @param history       the earliest instant the kind's history is complete from
	 * @return the new project's id
	 */
	public static UUID seedKindProject(JdbcTemplate jdbcTemplate, ObjectMapper mapper, PackRegistry packs,
		int retentionDays, Instant history) {
		return seedPresetProject(jdbcTemplate, mapper, packs, "minecraft", "minecraft", retentionDays, history);
	}

	/**
	 * Creates a project of any type with one kind enabled under the rules of one of the type's presets.
	 *
	 * @param jdbcTemplate  writes the project and the kind row
	 * @param mapper        writes the rules as JSON
	 * @param packs         supplies the preset the kind is copied from
	 * @param type          the project type
	 * @param preset        the preset of that type
	 * @param retentionDays the project's retention
	 * @param history       the earliest instant the kind's history is complete from
	 * @return the new project's id
	 */
	public static UUID seedPresetProject(JdbcTemplate jdbcTemplate, ObjectMapper mapper, PackRegistry packs, String type,
		String preset, int retentionDays, Instant history) {
		return seedRulesProject(jdbcTemplate, mapper, type, packs.require(type).presets().get(preset), retentionDays, history);
	}

	/**
	 * Creates a project of any type with one kind enabled under the given rules.
	 *
	 * @param jdbcTemplate  writes the project and the kind row
	 * @param mapper        writes the rules as JSON
	 * @param type          the project type
	 * @param rules         the rules, which also name the kind
	 * @param retentionDays the project's retention
	 * @param history       the earliest instant the kind's history is complete from, or {@code null} to let the first build
	 *                      decide
	 * @return the new project's id
	 */
	public static UUID seedRulesProject(JdbcTemplate jdbcTemplate, ObjectMapper mapper, String type, ActorRules rules,
		int retentionDays, Instant history) {
		UUID project = ProjectFixtures.seedProject(jdbcTemplate, retentionDays, false);
		jdbcTemplate.update("UPDATE projects SET type = ? WHERE id = ?", type, project);
		jdbcTemplate.update("INSERT INTO actor_kinds (project_id, kind, rules, history_from) VALUES (?, ?, CAST(? AS jsonb), ?)",
			project, rules.kind(), mapper.writeValueAsString(rules), history == null ? null : Timestamp.from(history));
		return project;
	}
}
