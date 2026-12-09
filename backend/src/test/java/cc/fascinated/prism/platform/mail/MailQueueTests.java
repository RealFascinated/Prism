package cc.fascinated.prism.platform.mail;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.IntegrationTestBase;
import com.github.kagkarlsson.scheduler.SchedulerClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class MailQueueTests extends IntegrationTestBase {

	@Autowired
	private Mailer mailer;
	@Autowired
	private SchedulerClient schedulerClient;
	@Autowired
	private MailPayloadCipher payloadCipher;
	@Autowired
	private JdbcTemplate jdbcTemplate;
	@Autowired
	private PlatformTransactionManager transactionManager;

	@AfterEach
	void dropQueuedMails() {
		jdbcTemplate.update("DELETE FROM scheduled_tasks WHERE task_name = 'send-email'");
	}

	private int queuedRows(String instanceId) {
		return jdbcTemplate.queryForObject(
			"SELECT count(*) FROM scheduled_tasks WHERE task_name = 'send-email' AND task_instance = ?", Integer.class,
			instanceId);
	}

	private void schedule(String instanceId) {
		String to = "queue-" + instanceId + "@refused.test";
		EmailJob job = new EmailJob(to, MailTemplate.PASSWORD_CHANGED, payloadCipher.encrypt(to, Map.of("name", "Q")));
		schedulerClient.scheduleIfNotExists(MailTasks.SEND_EMAIL.instance(instanceId).data(job).build(),
			Instant.now().plus(Duration.ofHours(1)));
	}

	@Test
	void schedulingJoinsTheCallersTransaction() {
		String rolledBack = UUID.randomUUID().toString();
		String committed = UUID.randomUUID().toString();
		TransactionTemplate transaction = new TransactionTemplate(transactionManager);

		transaction.executeWithoutResult((status) -> {
			schedule(rolledBack);
			status.setRollbackOnly();
		});
		transaction.executeWithoutResult((status) -> schedule(committed));

		assertThat(queuedRows(rolledBack)).isZero();
		assertThat(queuedRows(committed)).isOne();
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
