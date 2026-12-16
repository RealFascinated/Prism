package cc.fascinated.prism.platform.mail;

import cc.fascinated.prism.common.metrics.MeterNames;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * Renders a queued email and hands it to the SMTP server as multipart text and HTML. Kept apart from {@link Mailer}
 * because the {@code send-email} task depends on this and {@link Mailer} depends on the scheduler that runs the task.
 * Both outcome counters are registered at startup, since any application instance sharing the queue may deliver a
 * given mail.
 */
@Component
public class MailDelivery {

	private final JavaMailSender mailSender;
	private final MailTemplateRenderer renderer;
	private final OutgoingMailProperties properties;
	private final MailPayloadCipher payloadCipher;
	private final Counter delivered;
	private final Counter failed;

	public MailDelivery(JavaMailSender mailSender, MailTemplateRenderer renderer, OutgoingMailProperties properties,
		MailPayloadCipher payloadCipher, MeterRegistry meterRegistry) {
		this.payloadCipher = payloadCipher;
		this.delivered = meterRegistry.counter(MeterNames.MAIL_DELIVERIES, "outcome", "success");
		this.failed = meterRegistry.counter(MeterNames.MAIL_DELIVERIES, "outcome", "failure");
		this.mailSender = mailSender;
		this.renderer = renderer;
		this.properties = properties;
	}

	/**
	 * Sends one queued email. Called by the {@code send-email} task, which retries on failure.
	 *
	 * @param job the email to deliver
	 * @throws MailException when the SMTP server refuses or cannot be reached
	 */
	void deliver(EmailJob job) {
		MailTemplateRenderer.RenderedMail rendered = renderer.render(job.template(), payloadCipher.decrypt(job.to(), job.encryptedVariables()));
		try {
			MimeMessage message = mailSender.createMimeMessage();
			MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
			helper.setFrom(properties.from());
			helper.setTo(job.to());
			helper.setSubject(rendered.subject());
			helper.setText(rendered.text(), rendered.html());
			mailSender.send(message);
			delivered.increment();
		} catch (MessagingException exception) {
			failed.increment();
			throw new IllegalStateException("Could not build the email", exception);
		} catch (MailException exception) {
			failed.increment();
			throw exception;
		}
	}
}
