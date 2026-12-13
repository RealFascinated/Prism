package cc.fascinated.prism.platform.mail;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.Await;
import cc.fascinated.prism.support.IntegrationTestBase;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MailDeliveryRetryTests extends IntegrationTestBase {

	@Autowired
	private Mailer mailer;

	@AfterEach
	void dropFailingMails() {
		jdbcTemplate.update("DELETE FROM scheduled_tasks WHERE task_name = 'send-email'");
	}

	@Test
	void aRefusedMailStaysQueuedAndIsRetriedWithoutFailingTheCaller() throws Exception {
		String refused = "refused-" + UUID.randomUUID() + "@refused.test";

		mailer.send(refused, MailTemplate.PASSWORD_CHANGED, Map.of("name", "Retry", "link", "http://localhost:3000/x"));

		Await.untilAsserted(() -> assertThat(consecutiveFailures()).isGreaterThanOrEqualTo(2));
		assertThat(mailpit().mailsTo(refused)).isEmpty();
	}

	@Test
	void aQueuedMailIsDeliveredBySmtp() throws Exception {
		String email = "delivered-" + UUID.randomUUID() + "@example.com";

		mailer.send(email, MailTemplate.PASSWORD_CHANGED, Map.of("name", "Ada", "link", "http://localhost:3000/x"));

		assertThat(mailpit().awaitMails(email, 1)).hasSize(1);
	}

	private Integer consecutiveFailures() {
		return jdbcTemplate.queryForObject(
			"SELECT COALESCE(MAX(consecutive_failures), 0) FROM scheduled_tasks WHERE task_name = 'send-email'",
			Integer.class);
	}
}
