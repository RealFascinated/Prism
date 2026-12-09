package cc.fascinated.prism.platform.mail;

import com.github.kagkarlsson.scheduler.task.FailureHandler;
import com.github.kagkarlsson.scheduler.task.TaskDescriptor;
import com.github.kagkarlsson.scheduler.task.helper.OneTimeTask;
import com.github.kagkarlsson.scheduler.task.helper.Tasks;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The persistent db-scheduler task that delivers queued emails. A failed send is retried with doubling delays and
 * dropped after {@value #MAX_RETRIES} retries; the emailed tokens are long expired by then.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OutgoingMailProperties.class)
public class MailTasks {

	/** Delivers one email. Instance id: random, one per mail. */
	public static final TaskDescriptor<EmailJob> SEND_EMAIL = TaskDescriptor.of("send-email", EmailJob.class);

	static final int MAX_RETRIES = 8;

	@Bean
	public OneTimeTask<EmailJob> sendEmailTask(MailDelivery mailDelivery, OutgoingMailProperties properties) {
		return Tasks.oneTime(SEND_EMAIL)
			.onFailure(FailureHandler.<EmailJob>maxRetries(MAX_RETRIES).withBackoff(properties.retryBackoff(), 2.0)
				.thenRemove())
			.execute((instance, context) -> mailDelivery.deliver(instance.getData()));
	}
}
