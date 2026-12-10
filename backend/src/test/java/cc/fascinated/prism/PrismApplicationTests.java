package cc.fascinated.prism;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetailsService;

class PrismApplicationTests extends IntegrationTestBase {

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private ApplicationContext applicationContext;

	@Test
	void migrationsApplied() {
		Integer tableCount = jdbcTemplate.queryForObject(
			"SELECT count(*) FROM information_schema.tables WHERE table_name IN ('users', 'spring_session', 'scheduled_tasks')",
			Integer.class);
		assertThat(tableCount).isEqualTo(3);
	}

	@Test
	void noDefaultUserDetailsService() {
		assertThat(applicationContext.getBeanNamesForType(UserDetailsService.class)).isEmpty();
	}
}
