package cc.fascinated.prism.identity.auth.admin;

import cc.fascinated.prism.identity.auth.service.twofactor.TwoFactorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * The host-side rescue for a user who lost their authenticator and recovery codes. It runs once at startup when
 * {@code prism.admin.reset-2fa=<email>} is set, resets that account's 2FA and exits with 0, or with 1 when the
 * account does not exist. There is no UI or org-owner reset on purpose: only someone with access to the host can do
 * it.
 */
@Component
@ConditionalOnProperty("prism.admin.reset-2fa")
public class ResetTwoFactorCommand implements ApplicationRunner {

	private static final Logger LOGGER = LoggerFactory.getLogger(ResetTwoFactorCommand.class);

	private final TwoFactorService twoFactorService;
	private final ConfigurableApplicationContext context;
	private final String email;

	public ResetTwoFactorCommand(TwoFactorService twoFactorService, ConfigurableApplicationContext context,
		@Value("${prism.admin.reset-2fa}") String email) {
		this.twoFactorService = twoFactorService;
		this.context = context;
		this.email = email;
	}

	@Override
	public void run(ApplicationArguments arguments) {
		boolean found = twoFactorService.reset(email);
		if (found) {
			LOGGER.info("Two-factor authentication reset for {}", email);
		} else {
			LOGGER.error("No account with the email {}", email);
		}
		int exitCode = SpringApplication.exit(context, () -> found ? 0 : 1);
		System.exit(exitCode);
	}
}
