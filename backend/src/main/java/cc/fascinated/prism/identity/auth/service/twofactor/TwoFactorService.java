package cc.fascinated.prism.identity.auth.service.twofactor;

import cc.fascinated.prism.identity.auth.service.SessionManager;
import cc.fascinated.prism.identity.auth.service.UserTokenService;
import cc.fascinated.prism.identity.auth.service.throttle.LoginLockout;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.model.AuditTargetType;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.identity.auth.dto.twofactor.RecoveryCodesResponse;
import cc.fascinated.prism.identity.auth.dto.twofactor.TwoFactorChallengeResponse;
import cc.fascinated.prism.identity.auth.dto.twofactor.TwoFactorSetupResponse;
import cc.fascinated.prism.identity.auth.dto.twofactor.TwoFactorStatusResponse;
import cc.fascinated.prism.identity.auth.model.UserTokenKind;
import cc.fascinated.prism.identity.auth.service.throttle.LoginLockout.Scope;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.web.PublicUrlProperties;
import cc.fascinated.prism.platform.mail.MailTemplate;
import cc.fascinated.prism.platform.mail.Mailer;
import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.identity.user.UserService;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Optional TOTP two-factor authentication: enrolment, the second login step, recovery codes and the administrator
 * reset. Wrong codes and wrong passwords count against the {@link Scope#SECOND_FACTOR} lockout, which a correct
 * password at login does not reset. A login challenge is a five-minute single-use token stored hashed in
 * {@code user_tokens}; failed codes leave it usable (the lockout bounds the guesses) and a correct code spends it
 * in the same transaction as the code itself, so a rolled-back step never burns either.
 */
@Service
public class TwoFactorService {

	private final UserService userService;
	private final TotpService totpService;
	private final TotpSecretCipher cipher;
	private final RecoveryCodeService recoveryCodeService;
	private final UserTokenService userTokenService;
	private final SessionManager sessionManager;
	private final LoginLockout loginLockout;
	private final PasswordEncoder passwordEncoder;
	private final Mailer mailer;
	private final PublicUrlProperties publicUrl;
	private final AuditService auditService;
	private final TransactionTemplate transactionTemplate;
	private final Clock clock;

	public TwoFactorService(UserService userService, TotpService totpService, TotpSecretCipher cipher,
		RecoveryCodeService recoveryCodeService, UserTokenService userTokenService, SessionManager sessionManager,
		LoginLockout loginLockout, PasswordEncoder passwordEncoder, Mailer mailer, PublicUrlProperties publicUrl,
		AuditService auditService, TransactionTemplate transactionTemplate, Clock clock) {
		this.userService = userService;
		this.totpService = totpService;
		this.cipher = cipher;
		this.recoveryCodeService = recoveryCodeService;
		this.userTokenService = userTokenService;
		this.sessionManager = sessionManager;
		this.loginLockout = loginLockout;
		this.passwordEncoder = passwordEncoder;
		this.mailer = mailer;
		this.publicUrl = publicUrl;
		this.auditService = auditService;
		this.transactionTemplate = transactionTemplate;
		this.clock = clock;
	}

	/**
	 * Reports whether 2FA is on and how many recovery codes are left.
	 *
	 * @param userId the signed-in user
	 */
	@Transactional(readOnly = true)
	public TwoFactorStatusResponse status(UUID userId) {
		UserRow user = load(userId);
		return new TwoFactorStatusResponse(user.isTwoFactorEnabled(),
			user.isTwoFactorEnabled() ? recoveryCodeService.remaining(userId) : 0);
	}

	/**
	 * Generates a secret and stores it, encrypted, as pending until a code from it is confirmed. Calling it again
	 * before confirming replaces the pending secret.
	 *
	 * @param userId the signed-in user
	 * @return the secret and the {@code otpauth://} link for the authenticator app
	 * @throws ApiException 409 {@code two_factor_already_enabled}
	 */
	@Transactional
	public TwoFactorSetupResponse setup(UUID userId) {
		UserRow user = load(userId);
		if (user.isTwoFactorEnabled()) {
			throw alreadyEnabled();
		}
		String secret = totpService.newSecret();
		user.beginTwoFactorSetup(cipher.encrypt(userId, secret), clock.instant());
		userService.resetTotpCounter(userId);
		return new TwoFactorSetupResponse(secret, totpService.otpauthUri(user, secret));
	}

	/**
	 * Confirms the pending secret with a code, turns 2FA on, issues the first recovery codes, ends the user's other
	 * sessions and emails a notice.
	 *
	 * @param userId the signed-in user
	 * @param code the code from the authenticator app
	 * @param sessionId the current session, which stays signed in
	 * @param ip the client address, for the lockout
	 * @return the recovery codes, shown only this once
	 * @throws ApiException 409 {@code two_factor_already_enabled} or {@code two_factor_setup_required}, 400
	 * {@code invalid_two_factor_code}, 429 {@code account_locked}
	 */
	@Transactional
	public RecoveryCodesResponse enable(UUID userId, String code, String sessionId, String ip) {
		UserRow user = load(userId);
		if (user.isTwoFactorEnabled()) {
			throw alreadyEnabled();
		}
		if (user.getTotpSecretEncrypted() == null) {
			throw new ApiException(HttpStatus.CONFLICT, "two_factor_setup_required",
				"Start the setup first to get a secret");
		}
		requireCode(user, code, ip);
		UserRow confirmed = load(userId);
		confirmed.enableTwoFactor(clock.instant());
		RecoveryCodesResponse codes = new RecoveryCodesResponse(recoveryCodeService.replaceAll(userId));
		sessionManager.endOthers(userId, sessionId);
		sendNotice(confirmed, MailTemplate.TWO_FACTOR_ENABLED);
		recordChange(AuditAction.TWO_FACTOR_ENABLED, userId);
		return codes;
	}

	/**
	 * Turns 2FA off after re-checking the password and a second factor, ends the user's other sessions and emails a
	 * notice.
	 *
	 * @param userId the signed-in user
	 * @param password the account password
	 * @param code an authenticator code, or {@code null} when a recovery code is sent
	 * @param recoveryCode an unused recovery code, or {@code null} when a code is sent
	 * @param sessionId the current session, which stays signed in
	 * @param ip the client address, for the lockout
	 * @throws ApiException 409 {@code two_factor_not_enabled}, 400 {@code invalid_password} or
	 * {@code invalid_two_factor_code}, 429 {@code account_locked}
	 */
	@Transactional
	public void disable(UUID userId, String password, String code, String recoveryCode, String sessionId, String ip) {
		UserRow user = requireEnabled(userId);
		requirePassword(user, password, ip);
		requireSecondFactor(user, code, recoveryCode, ip);
		clearTwoFactor(userId);
		sessionManager.endOthers(userId, sessionId);
		sendNotice(load(userId), MailTemplate.TWO_FACTOR_DISABLED);
		recordChange(AuditAction.TWO_FACTOR_DISABLED, userId);
	}

	/**
	 * Replaces the recovery codes with a new set; the old ones stop working.
	 *
	 * @param userId the signed-in user
	 * @param password the account password
	 * @param code an authenticator code
	 * @param ip the client address, for the lockout
	 * @return the new codes, shown only this once
	 * @throws ApiException 409 {@code two_factor_not_enabled}, 400 {@code invalid_password} or
	 * {@code invalid_two_factor_code}, 429 {@code account_locked}
	 */
	@Transactional
	public RecoveryCodesResponse regenerateRecoveryCodes(UUID userId, String password, String code, String ip) {
		UserRow user = requireEnabled(userId);
		requirePassword(user, password, ip);
		requireCode(user, code, ip);
		return new RecoveryCodesResponse(recoveryCodeService.replaceAll(userId));
	}

	/**
	 * Starts the second login step after a correct password.
	 *
	 * @param user the user whose password was right and who has 2FA on
	 * @return the challenge to send back with a code
	 */
	public TwoFactorChallengeResponse issueChallenge(UserRow user) {
		return new TwoFactorChallengeResponse(true, userTokenService.issue(user.getId(), UserTokenKind.TWO_FACTOR_CHALLENGE));
	}

	/**
	 * Completes a login with the second factor. The code is checked and the challenge spent in one short transaction,
	 * and a wrong code is recorded only after that transaction has rolled back, so a failed attempt never holds two
	 * database connections at once.
	 *
	 * @param challengeToken the token from the password step
	 * @param code an authenticator code, or {@code null} when a recovery code is sent
	 * @param recoveryCode an unused recovery code, or {@code null} when a code is sent
	 * @param ip the client address, for the lockout
	 * @return the user to start a session for
	 * @throws ApiException 401 {@code invalid_challenge}, 400 {@code invalid_two_factor_code}, 429
	 * {@code account_locked}
	 */
	public UserRow completeLogin(String challengeToken, String code, String recoveryCode, String ip) {
		UUID userId = peekChallenge(challengeToken);
		UserRow user = userService.findActiveById(userId).filter(UserRow::isTwoFactorEnabled)
			.orElseThrow(TwoFactorService::invalidChallenge);
		try {
			transactionTemplate.executeWithoutResult((status) -> {
				requireSecondFactor(user, code, recoveryCode, ip);
				try {
					userTokenService.redeem(challengeToken, UserTokenKind.TWO_FACTOR_CHALLENGE);
				} catch (ApiException exception) {
					throw invalidChallenge();
				}
			});
		} catch (ApiException exception) {
			if ("invalid_two_factor_code".equals(exception.getCode())) {
				auditService.recordIndependently(AuditEvent.of(AuditAction.USER_LOGIN_FAILED)
					.actor(user.getId(), user.getEmail()).detail(AuditDetailKey.METHOD, "two_factor"));
			}
			throw exception;
		}
		return user;
	}

	/**
	 * Turns 2FA off for an account without any proof, for the administrator command that rescues a locked-out user:
	 * removes the secret and recovery codes, ends every session, lifts the lockouts and emails the user.
	 *
	 * @param email the account address, in any letter case
	 * @return {@code false} when no such account exists
	 */
	@Transactional
	public boolean reset(String email) {
		Optional<UserRow> found = userService.findByEmail(email.strip());
		if (found.isEmpty()) {
			return false;
		}
		UserRow user = found.get();
		boolean wasEnabled = user.isTwoFactorEnabled();
		clearTwoFactor(user.getId());
		sessionManager.endAll(user.getId());
		loginLockout.clear(user.getEmail());
		auditService.record(AuditEvent.of(AuditAction.TWO_FACTOR_RESET).target(AuditTargetType.USER, user.getId())
			.detail(AuditDetailKey.REASON, "administrator command"));
		if (wasEnabled) {
			sendNotice(load(user.getId()), MailTemplate.TWO_FACTOR_DISABLED);
		}
		return true;
	}

	private void recordChange(AuditAction action, UUID userId) {
		auditService.record(AuditEvent.of(action).actor(userId).target(AuditTargetType.USER, userId));
	}

	private UserRow requireEnabled(UUID userId) {
		UserRow user = load(userId);
		if (!user.isTwoFactorEnabled()) {
			throw new ApiException(HttpStatus.CONFLICT, "two_factor_not_enabled", "Two-factor authentication is not on");
		}
		return user;
	}

	private void clearTwoFactor(UUID userId) {
		load(userId).disableTwoFactor(clock.instant());
		userService.resetTotpCounter(userId);
		recoveryCodeService.deleteAll(userId);
	}

	private void requirePassword(UserRow user, String password, String ip) {
		loginLockout.assertNotLocked(Scope.SECOND_FACTOR, user.getEmail(), ip);
		if (!passwordEncoder.matches(password, user.getPasswordHash())) {
			loginLockout.recordFailure(Scope.SECOND_FACTOR, user.getEmail(), ip);
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_password", "The password is not right");
		}
	}

	private void requireCode(UserRow user, String code, String ip) {
		requireAccepted(user, ip, () -> totpService.verifyAndConsume(user, code));
	}

	private void requireSecondFactor(UserRow user, String code, String recoveryCode, String ip) {
		boolean hasCode = code != null && !code.isBlank();
		boolean hasRecoveryCode = recoveryCode != null && !recoveryCode.isBlank();
		if (hasCode == hasRecoveryCode) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "validation_failed", "Send either code or recoveryCode");
		}
		requireAccepted(user, ip, () -> hasCode ? totpService.verifyAndConsume(user, code)
			: recoveryCodeService.consume(user.getId(), recoveryCode));
	}

	/**
	 * Runs a second-factor check inside the lockout: refuses while locked, records a failure for a wrong answer and
	 * clears the failures for a right one. The check runs only after the lockout check has passed.
	 *
	 * @param user the user being checked
	 * @param ip the client address, for the lockout
	 * @param check the code or recovery-code check
	 */
	private void requireAccepted(UserRow user, String ip, BooleanSupplier check) {
		loginLockout.assertNotLocked(Scope.SECOND_FACTOR, user.getEmail(), ip);
		if (!check.getAsBoolean()) {
			throw failedCode(user, ip);
		}
		loginLockout.reset(Scope.SECOND_FACTOR, user.getEmail(), ip);
	}

	private ApiException failedCode(UserRow user, String ip) {
		loginLockout.recordFailure(Scope.SECOND_FACTOR, user.getEmail(), ip);
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_two_factor_code", "The code is not right");
	}

	private UUID peekChallenge(String challengeToken) {
		try {
			return userTokenService.peek(challengeToken, UserTokenKind.TWO_FACTOR_CHALLENGE);
		} catch (ApiException exception) {
			throw invalidChallenge();
		}
	}

	private void sendNotice(UserRow user, MailTemplate template) {
		mailer.send(user.getEmail(), template,
			Map.of("name", user.getDisplayName(), "link", publicUrl.link("/forgot-password", null, null)));
	}

	private UserRow load(UUID userId) {
		return userService.findActiveById(userId).orElseThrow(
			() -> new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "Sign in to continue"));
	}

	private static ApiException alreadyEnabled() {
		return new ApiException(HttpStatus.CONFLICT, "two_factor_already_enabled",
			"Two-factor authentication is already on");
	}

	private static ApiException invalidChallenge() {
		return new ApiException(HttpStatus.UNAUTHORIZED, "invalid_challenge", "Sign in again to continue");
	}
}
