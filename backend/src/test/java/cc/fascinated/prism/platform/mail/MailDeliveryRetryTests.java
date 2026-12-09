package cc.fascinated.prism.platform.mail;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class MailDeliveryRetryTests extends IntegrationTestBase {

	@Autowired
	private Mailer mailer;
	@Autowired
	private JdbcTemplate jdbcTemplate;

	@AfterEach
	void dropFailingMails() {
		jdbcTemplate.update("DELETE FROM scheduled_tasks WHERE task_name = 'send-email'");
	}

	@Test
	void aRefusedMailStaysQueuedAndIsRetriedWithoutFailingTheCaller() throws Exception {
		String refused = "refused-" + UUID.randomUUID() + "@refused.test";

		mailer.send(refused, MailTemplate.PASSWORD_CHANGED, Map.of("name", "Retry", "link", "http://localhost:3000/x"));

		long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		Integer failures = 0;
		while (System.nanoTime() < deadline && failures < 2) {
			Thread.sleep(250);
			failures = jdbcTemplate.queryForObject(
				"SELECT COALESCE(MAX(consecutive_failures), 0) FROM scheduled_tasks WHERE task_name = 'send-email'",
				Integer.class);
		}
		assertThat(failures).isGreaterThanOrEqualTo(2);
		assertThat(mailpit().mailsTo(refused)).isEmpty();
	}

	@Test
	void aQueuedMailIsDeliveredBySmtp() throws Exception {
		String email = "delivered-" + UUID.randomUUID() + "@example.com";

		mailer.send(email, MailTemplate.PASSWORD_CHANGED, Map.of("name", "Ada", "link", "http://localhost:3000/x"));

		assertThat(mailpit().awaitMails(email, 1)).hasSize(1);
	}
}
