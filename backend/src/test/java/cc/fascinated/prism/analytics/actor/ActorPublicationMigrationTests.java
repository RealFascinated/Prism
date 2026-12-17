package cc.fascinated.prism.analytics.actor;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Checks the V11 migration: the published revision is the one Postgres pointer readers pin, so it must exist, be
 * non-null and start at zero for every kind.
 */
class ActorPublicationMigrationTests extends IntegrationTestBase {

	@Test
	void publishedRevisionIsANonNullBigintDefaultingToZero() {
		Map<String, Object> column = jdbcTemplate.queryForMap("SELECT data_type, is_nullable, column_default "
			+ "FROM information_schema.columns WHERE table_name = 'actor_kinds' AND column_name = 'published_revision'");

		assertThat(column).containsEntry("data_type", "bigint").containsEntry("is_nullable", "NO");
		assertThat(String.valueOf(column.get("column_default"))).startsWith("0");
	}
}
