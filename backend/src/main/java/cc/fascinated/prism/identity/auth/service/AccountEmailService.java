package cc.fascinated.prism.identity.auth.service;

import cc.fascinated.prism.identity.auth.config.AuthProperties;
import cc.fascinated.prism.identity.auth.service.throttle.AttemptThrottle;
import cc.fascinated.prism.identity.auth.service.throttle.LoginLockout;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.identity.auth.model.UserTokenKind;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.time.Durations;
import cc.fascinated.prism.common.web.PublicUrlProperties;
import cc.fascinated.prism.platform.mail.MailTemplate;
import cc.fascinated.prism.platform.mail.Mailer;
import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.identity.user.UserService;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The emailed account flows: verifying an address and resetting a forgotten password. The two request methods answer
 * at once and do their lookup in the background, so a request costs the same whether or not the email has an account
 * and neither the response nor its timing reveals which addresses exist.
 */
@Service
public class AccountEmailService {

	private static final Logger LOGGER = LoggerFactory.getLogger(AccountEmailService.class);

	private final UserService userService;
	private final UserTokenService userTokenService;
	private final Mailer mailer;
	private final SessionManager sessionManager;
	private final LoginLockout loginLockout;
	private final PasswordEncoder passwordEncoder;
	private final PublicUrlProperties publicUrl;
	private final AsyncTaskExecutor backgroundExecutor;
	private final AuditService auditService;
	private final TransactionTemplate transactionTemplate;
	private final AttemptThrottle attemptThrottle;
	private final AuthProperties.Throttle throttle;

	public AccountEmailService(UserService userService, UserTokenService userTokenService, Mailer mailer,
		SessionManager sessionManager, LoginLockout loginLockout, PasswordEncoder passwordEncoder,
		PublicUrlProperties publicUrl, @Qualifier("applicationTaskExecutor") AsyncTaskExecutor backgroundExecutor,
		TransactionTemplate transactionTemplate, AuditService auditService, AttemptThrottle attemptThrottle,
		AuthProperties authProperties) {
		this.userService = userService;
		this.userTokenService = userTokenService;
		this.mailer = mailer;
		this.sessionManager = sessionManager;
		this.loginLockout = loginLockout;
		this.passwordEncoder = passwordEncoder;
		this.publicUrl = publicUrl;
		this.backgroundExecutor = backgroundExecutor;
		this.auditService = auditService;
		this.attemptThrottle = attemptThrottle;
		this.throttle = authProperties.throttle();
		this.transactionTemplate = transactionTemplate;
	}

	/**
	 * Emails a new verification link to an unverified, enabled account. Does nothing for any other address.
	 *
	 * @param email the address to verify, in any letter case
	 * @param ip the client address, for the request limit
	 * @throws ApiException 429 {@code too_many_requests} when the address or IP asked too often
	 */
	public void requestVerification(String email, String ip) {
		assertWithinLimits("verification", email, ip);
		runInBackground("verification email", () -> userService.findByEmail(email.strip())
			.filter((user) -> !user.isDisabled() && !user.isEmailVerified())
			.ifPresent((user) -> sendTokenMail(user, UserTokenKind.EMAIL_VERIFICATION, MailTemplate.EMAIL_VERIFICATION,
				"/verify-email")));
	}

	/**
	 * Marks the address behind a verification link as verified.
	 *
	 * @param token the raw token from the link
	 * @throws ApiException 400 {@code invalid_token} or 410 {@code token_expired}
	 */
	public void verifyEmail(String token) {
		transactionTemplate.executeWithoutResult((status) -> {
			UUID userId = userTokenService.redeem(token, UserTokenKind.EMAIL_VERIFICATION);
			userService.markEmailVerified(userId);
			auditService.record(AuditEvent.of(AuditAction.USER_EMAIL_VERIFIED).actor(userId)
				.target(AuditTargetType.USER, userId));
		});
	}

	/**
	 * Emails a password reset link to an enabled account. Does nothing for any other address.
	 *
	 * @param email the account address, in any letter case
	 * @param ip the client address, for the request limit
	 * @throws ApiException 429 {@code too_many_requests} when the address or IP asked too often
	 */
	public void requestPasswordReset(String email, String ip) {
		assertWithinLimits("password-reset", email, ip);
		runInBackground("password reset email", () -> userService.findByEmail(email.strip())
			.filter((user) -> !user.isDisabled())
			.ifPresent((user) -> sendTokenMail(user, UserTokenKind.PASSWORD_RESET, MailTemplate.PASSWORD_RESET,
				"/reset-password")));
	}

	/**
	 * Sets a new password from a reset link: the token is used up, every session of the user ends, the login lockout
	 * is lifted and the user is told by email.
	 *
	 * @param token the raw token from the link
	 * @param newPassword the new password, already checked against the password rules
	 * @throws ApiException 400 {@code invalid_token} or 410 {@code token_expired}
	 */
	public void resetPassword(String token, String newPassword) {
		UserRow user = transactionTemplate.execute((status) -> {
			UUID userId = userTokenService.redeem(token, UserTokenKind.PASSWORD_RESET);
			UserRow changed = userService.changePasswordAndVerifyEmail(userId, passwordEncoder.encode(newPassword))
				.orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "invalid_token", "This link is not valid"));
			sessionManager.endAll(userId);
			auditService.record(AuditEvent.of(AuditAction.USER_PASSWORD_RESET).actor(userId)
				.target(AuditTargetType.USER, userId));
			mailer.send(changed.getEmail(), MailTemplate.PASSWORD_CHANGED,
				Map.of("name", changed.getDisplayName(), "link", publicUrl.link("/forgot-password", null, null)));
			return changed;
		});
		loginLockout.clear(user.getEmail());
	}

	private void assertWithinLimits(String action, String email, String ip) {
		attemptThrottle.assertAllowed(action + "-email", email, throttle.emailRequests(), throttle.window());
		attemptThrottle.assertAllowed(action + "-ip", ip, throttle.ipRequests(), throttle.window());
	}

	private void sendTokenMail(UserRow user, UserTokenKind kind, MailTemplate template, String path) {
		transactionTemplate.executeWithoutResult((status) -> {
			String token = userTokenService.issue(user.getId(), kind);
			mailer.send(user.getEmail(), template, Map.of("name", user.getDisplayName(),
				"link", publicUrl.link(path, "token", token), "expiresIn", Durations.describe(kind.lifetime())));
		});
	}

	private void runInBackground(String description, Runnable work) {
		backgroundExecutor.execute(() -> {
			try {
				work.run();
			} catch (RuntimeException exception) {
				LOGGER.error("Background {} failed", description, exception);
			}
		});
	}
}
