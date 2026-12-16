package cc.fascinated.prism.analytics.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.pack.service.PackRegistry;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.ObjectMapper;

/**
 * Keeps the generic kind that V8 backfills into existing projects equal to the generic preset that new projects copy.
 */
class ActorKindMigrationTests extends IntegrationTestBase {

	private static final Pattern BACKFILLED_RULES = Pattern.compile("'(\\{[^']*\\})'::jsonb");

	@Autowired
	private PackRegistry packRegistry;

	@Autowired
	private ObjectMapper objectMapper;

	@Test
	void backfilledGenericRulesMatchTheGenericPreset() throws Exception {
		String migration = new ClassPathResource("db/migration/postgres/V8__actor_kinds.sql")
			.getContentAsString(StandardCharsets.UTF_8);
		Matcher matcher = BACKFILLED_RULES.matcher(migration);
		assertThat(matcher.find()).isTrue();

		ActorRules backfilled = objectMapper.readValue(matcher.group(1), ActorRules.class);
		assertThat(backfilled).isEqualTo(packRegistry.require("generic").presets().get("generic"));
	}
}
