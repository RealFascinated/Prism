package cc.fascinated.prism.platform.mail;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class MailQueueTests extends IntegrationTestBase {

	@Autowired
	private Mailer mailer;
	@Autowired
	private PlatformTransactionManager transactionManager;

	@AfterEach
	void dropQueuedMails() {
		jdbcTemplate.update("DELETE FROM scheduled_tasks WHERE task_name = 'send-email'");
	}

	private List<String> queuedMailIds() {
		return jdbcTemplate.queryForList("SELECT task_instance FROM scheduled_tasks WHERE task_name = 'send-email'",
			String.class);
	}

	@Test
	void sendJoinsTheCallersTransaction() {
		String refused = "joins@refused.test";
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);
		List<String> queuedBefore = queuedMailIds();

		transaction.executeWithoutResult((status) -> {
			mailer.send(refused, MailTemplate.PASSWORD_CHANGED, Map.of("name", "Q"));
			status.setRollbackOnly();
		});
		assertThat(queuedBefore).containsAll(queuedMailIds());

		transaction.executeWithoutResult((status) -> mailer.send(refused, MailTemplate.PASSWORD_CHANGED, Map.of("name", "Q")));
		assertThat(queuedMailIds()).filteredOn((id) -> !queuedBefore.contains(id)).hasSize(1);
	}

	@Test
	void queuedMailKeepsEmailedTokensOutOfThePlaintextTaskData() {
		String refused = "secret-" + UUID.randomUUID() + "@refused.test";
		String token = "TOKEN-" + UUID.randomUUID();

		new TransactionTemplate(transactionManager).executeWithoutResult((status) -> mailer.send(refused,
			MailTemplate.PASSWORD_CHANGED, Map.of("name", "Eve", "link", "http://localhost:3000/x?token=" + token)));

		byte[] taskData = jdbcTemplate.queryForObject(
			"SELECT task_data FROM scheduled_tasks WHERE task_name = 'send-email' ORDER BY execution_time DESC LIMIT 1",
			byte[].class);
		assertThat(new String(taskData, StandardCharsets.ISO_8859_1)).doesNotContain(token);
	}
}
