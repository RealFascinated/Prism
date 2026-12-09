package cc.fascinated.prism;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PrismApplicationTests extends IntegrationTestBase {

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void migrationsApplied() {
		Integer tableCount = jdbcTemplate.queryForObject(
			"SELECT count(*) FROM information_schema.tables WHERE table_name IN ('users', 'spring_session', 'scheduled_tasks')",
			Integer.class);
		assertThat(tableCount).isEqualTo(3);
	}
}
