package cc.fascinated.prism.identity.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.identity.auth.config.LoginSessionContext;
import cc.fascinated.prism.support.AccountFixtures.Account;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;

class SessionStoreTests extends IntegrationTestBase {

	@Autowired
	private SessionRepository<? extends Session> sessionRepository;
	@Autowired
	private SessionManager sessionManager;

	private Account first;
	private Account second;

	@BeforeEach
	void seed() throws Exception {
		accounts().reset();
		first = accounts().signUp();
		second = accounts().signUp();
		jdbcTemplate.update("DELETE FROM spring_session");
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private String store(UUID userId, boolean admin) {
		Session session = sessionRepository.createSession();
		session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
			LoginSessionContext.create(userId, admin));
		((SessionRepository) sessionRepository).save(session);
		return session.getId();
	}

	private int sessionsOf(UUID userId) {
		return jdbcTemplate.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?",
			Integer.class, userId.toString());
	}

	@Test
	void theLoginComesBackFromTheStoredBytes() {
		String adminSessionId = store(first.id(), true);
		String userSessionId = store(second.id(), false);

		for (boolean admin : new boolean[] {true, false}) {
			UUID userId = admin ? first.id() : second.id();
			Session loaded = sessionRepository.findById(admin ? adminSessionId : userSessionId);
			SecurityContext context = loaded
				.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
			assertThat(context.getAuthentication().getPrincipal()).isEqualTo(new AuthenticatedUser(userId, admin));
			assertThat(sessionsOf(userId)).isEqualTo(1);
		}
		assertThat(jdbcTemplate.queryForObject("SELECT max(length(attribute_bytes)) FROM spring_session_attributes",
			Integer.class)).isEqualTo(17);
	}

	@Test
	void endingSessionsLeavesOtherUsersAndTheKeptSessionAlone() {
		String kept = store(first.id(), false);
		store(first.id(), false);
		store(first.id(), false);
		String otherUsers = store(second.id(), false);

		sessionManager.endOthers(first.id(), kept);
		assertThat(sessionRepository.findById(kept)).isNotNull();
		assertThat(sessionsOf(first.id())).isEqualTo(1);
		assertThat(sessionsOf(second.id())).isEqualTo(1);

		sessionManager.endAll(first.id());
		assertThat(sessionsOf(first.id())).isZero();
		assertThat(sessionRepository.findById(otherUsers)).isNotNull();
		assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM spring_session_attributes", Integer.class))
			.isEqualTo(1);
	}
}
