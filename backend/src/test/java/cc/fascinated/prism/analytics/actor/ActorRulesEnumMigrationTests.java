package cc.fascinated.prism.analytics.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Checks the V14 migration: a stored PLATFORM acquisition comes out as an ENUM with the Minecraft values, for both the
 * published and the pending rules, and the other dimensions are left as they were.
 */
class ActorRulesEnumMigrationTests extends IntegrationTestBase {

	private static final String PLATFORM_RULES = """
		{"version":1,"kind":"player","label":"Player","keyKinds":["SECRET"],
		 "identity":{"field":"player_uuid","format":"CANONICAL_UUID"},
		 "required":{"player_name":"TEXT"},"partition":null,"mode":"NONE","streams":[],
		 "inactivitySeconds":null,"activity":[],
		 "acquisition":[{"key":"join_host","format":"DNS","maxLength":253},
		   {"key":"platform","format":"PLATFORM","maxLength":7}]}""";

	private static final String EXPECTED_ACQUISITION = """
		[{"key":"join_host","format":"DNS","maxLength":253},
		 {"key":"platform","format":"ENUM","maxLength":7,"values":["java","bedrock"]}]""";

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	void rewritesStoredPlatformAcquisitionToTheMinecraftEnum() throws Exception {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 396, false);
		jdbcTemplate.update("INSERT INTO actor_kinds (project_id, kind, rules, pending_rules) "
			+ "VALUES (?, 'player', CAST(? AS jsonb), CAST(? AS jsonb))", projectId, PLATFORM_RULES, PLATFORM_RULES);

		String migration = new ClassPathResource("db/migration/postgres/V14__actor_rules_enum_format.sql")
			.getContentAsString(StandardCharsets.UTF_8);
		jdbcTemplate.execute(migration);

		JsonNode expected = objectMapper.readTree(EXPECTED_ACQUISITION);
		String[] stored = jdbcTemplate.queryForObject("SELECT rules::text || '|' || pending_rules::text "
			+ "FROM actor_kinds WHERE project_id = ?", String.class, projectId).split("\\|", 2);
		assertThat(objectMapper.readTree(stored[0]).get("acquisition")).isEqualTo(expected);
		assertThat(objectMapper.readTree(stored[1]).get("acquisition")).isEqualTo(expected);
	}
}
