package cc.fascinated.prism.identity.user;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Booting the context already proves {@code ddl-auto: validate} accepts the {@code citext} email and the text+CHECK
 * role mapping; these tests prove the behaviour on top: UUIDv7 ids, uppercase role values and case-insensitive lookup.
 */
class UserRepositoryTests extends IntegrationTestBase {

	@Autowired
	private UserRepository userRepository;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private Clock clock;

	private UserRow save(String email, UserRole role) {
		return userRepository.saveAndFlush(new UserRow(email, "hash", "Name", role, null, clock.instant()));
	}

	@Test
	void generatesUuidV7IdsInTimeOrder() {
		UserRow first = save("v7-a-" + UUID.randomUUID() + "@example.com", UserRole.USER);
		UserRow second = save("v7-b-" + UUID.randomUUID() + "@example.com", UserRole.USER);

		assertThat(first.getId().version()).isEqualTo(7);
		assertThat(second.getId().version()).isEqualTo(7);
		assertThat(first.getId().compareTo(second.getId())).isNegative();
	}

	@Test
	void storesRoleAsUppercaseText() {
		UserRow admin = save("role-" + UUID.randomUUID() + "@example.com", UserRole.ADMIN);

		assertThat(jdbcTemplate.queryForObject("SELECT role FROM users WHERE id = ?", String.class, admin.getId()))
			.isEqualTo("ADMIN");
	}

	@Test
	void findsByEmailIgnoringCase() {
		String local = "citext-" + UUID.randomUUID();
		UserRow saved = save(local + "@Example.com", UserRole.USER);

		assertThat(userRepository.findByEmail(local.toUpperCase() + "@EXAMPLE.COM")).map(UserRow::getId)
			.contains(saved.getId());
		assertThat(userRepository.findByEmail("other-" + local + "@example.com")).isEmpty();
	}
}
