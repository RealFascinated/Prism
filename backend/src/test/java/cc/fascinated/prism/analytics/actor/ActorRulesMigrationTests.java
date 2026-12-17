package cc.fascinated.prism.analytics.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;

/**
 * Checks the V12 migration: a kind stored with the old stream names and keys comes out as the preset the pack now
 * declares, for both the published and the pending rules.
 */
class ActorRulesMigrationTests extends IntegrationTestBase {

	private static final String OLD_MINECRAFT_RULES = """
		{"version":1,"kind":"player","label":"Player","keyKinds":["SECRET"],
		 "identity":{"field":"player_uuid","format":"CANONICAL_UUID"},
		 "required":{"player_name":"TEXT","server":"UUIDV7"},"partition":"server","mode":"LIFECYCLE",
		 "streams":[
		   {"id":"BACKEND","join":"player.join","heartbeat":"player.heartbeat","quit":"player.quit",
		    "switchEvent":null,"graceSeconds":60,
		    "keys":{"toServer":"to_server","fromServer":"from_server","maxNameLength":64,
		      "rejoinGrace":"rejoin_grace_ms","maxRejoinGraceMillis":300000,
		      "activityWindow":{"activeKey":"active_ms","windowKey":"window_ms","maxWindowMillis":300000}}},
		   {"id":"NETWORK","join":"network.join","heartbeat":"network.heartbeat","quit":"network.quit",
		    "switchEvent":"network.switch","graceSeconds":60,
		    "keys":{"toServer":"to_server","fromServer":"from_server","maxNameLength":64,
		      "rejoinGrace":"rejoin_grace_ms","maxRejoinGraceMillis":300000,"activityWindow":null}}],
		 "inactivitySeconds":null,"activity":["player.join","player.heartbeat"],
		 "acquisition":[{"key":"join_host","format":"DNS","maxLength":253},
		   {"key":"country","format":"ISO_ALPHA2","maxLength":2},{"key":"platform","format":"ENUM","maxLength":7,"values":["java","bedrock"]}]}""";

	@Autowired
	private PackRegistry packRegistry;

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	void rewritesStoredStreamsToTheNeutralShapeTheMinecraftPackDeclares() throws Exception {
		UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 395, false);
		jdbcTemplate.update("INSERT INTO actor_kinds (project_id, kind, rules, pending_rules) "
			+ "VALUES (?, 'player', CAST(? AS jsonb), CAST(? AS jsonb))", projectId, OLD_MINECRAFT_RULES,
			OLD_MINECRAFT_RULES);

		String migration = new ClassPathResource("db/migration/postgres/V12__actor_rules_neutral_names.sql")
			.getContentAsString(StandardCharsets.UTF_8);
		jdbcTemplate.execute(migration);

		ActorRules expected = packRegistry.require("minecraft").presets().get("minecraft");
		String[] stored = jdbcTemplate.queryForObject("SELECT rules::text || '|' || pending_rules::text "
			+ "FROM actor_kinds WHERE project_id = ?", String.class, projectId).split("\\|", 2);
		assertThat(objectMapper.readValue(stored[0], ActorRules.class)).isEqualTo(expected);
		assertThat(objectMapper.readValue(stored[1], ActorRules.class)).isEqualTo(expected);
	}
}
