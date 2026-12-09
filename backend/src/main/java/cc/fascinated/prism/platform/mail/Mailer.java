package cc.fascinated.prism.platform.mail;

import com.github.kagkarlsson.scheduler.SchedulerClient;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Queues the application's emails. {@link #send} stores a persistent db-scheduler task in the caller's transaction
 * (the scheduler uses a transaction-aware DataSource), so the mail is queued if and only if the business change
 * commits, an SMTP outage never blocks or fails the request and the mail is retried until the server is back.
 */
@Service
public class Mailer {

	private final SchedulerClient schedulerClient;
	private final MailPayloadCipher payloadCipher;
	private final Clock clock;

	public Mailer(SchedulerClient schedulerClient, MailPayloadCipher payloadCipher, Clock clock) {
		this.schedulerClient = schedulerClient;
		this.payloadCipher = payloadCipher;
		this.clock = clock;
	}

	/**
	 * Queues an email for delivery, atomically with the current transaction (at once when there is none).
	 *
	 * @param to recipient address
	 * @param template which email to send
	 * @param variables values for the template placeholders
	 */
	public void send(String to, MailTemplate template, Map<String, String> variables) {
		EmailJob job = new EmailJob(to, template, payloadCipher.encrypt(to, variables));
		schedulerClient.scheduleIfNotExists(
			MailTasks.SEND_EMAIL.instance(UUID.randomUUID().toString()).data(job).build(), clock.instant());
	}
}
