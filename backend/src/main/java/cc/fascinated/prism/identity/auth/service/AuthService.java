package cc.fascinated.prism.identity.auth.service;

import cc.fascinated.prism.identity.auth.config.AuthProperties;
import cc.fascinated.prism.identity.auth.service.throttle.AttemptThrottle;
import cc.fascinated.prism.identity.auth.service.throttle.LoginLockout.Scope;
import cc.fascinated.prism.identity.auth.service.throttle.LoginLockout;
import cc.fascinated.prism.platform.audit.model.AuditAction;
import cc.fascinated.prism.platform.audit.model.AuditDetailKey;
import cc.fascinated.prism.platform.audit.model.AuditEvent;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.metrics.MeterNames;
import cc.fascinated.prism.identity.user.UserRow;
import cc.fascinated.prism.identity.user.UserService;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Checks login credentials. Unknown emails still pay for one password hash comparison and fail with the same error
 * as a wrong password, so neither the response nor its timing reveals which emails have accounts.
 */
@Service
public class AuthService {

	private final UserService userService;
	private final PasswordEncoder passwordEncoder;
	private final LoginLockout loginLockout;
	private final AuditService auditService;
	private final MeterRegistry meterRegistry;
	private final AttemptThrottle attemptThrottle;
	private final AuthProperties properties;
	private final String dummyHash;

	public AuthService(UserService userService, PasswordEncoder passwordEncoder, LoginLockout loginLockout,
		AuditService auditService, MeterRegistry meterRegistry, AttemptThrottle attemptThrottle,
		AuthProperties properties) {
		this.userService = userService;
		this.passwordEncoder = passwordEncoder;
		this.loginLockout = loginLockout;
		this.auditService = auditService;
		this.meterRegistry = meterRegistry;
		this.attemptThrottle = attemptThrottle;
		this.properties = properties;
		this.dummyHash = passwordEncoder.encode("prism-dummy-password");
	}

	/**
	 * Verifies credentials and applies the lockout.
	 *
	 * @param email the submitted email, in any letter case
	 * @param ip the client address, part of the lockout key
	 * @throws ApiException 401 {@code invalid_credentials}, 403 {@code email_not_verified} once the password is right
	 * but the address is not verified, 429 {@code account_locked} while locked, or 503 {@code server_busy} when too many
	 * hashes are already running
	 */
	public UserRow authenticate(String email, String password, String ip) {
		try {
			loginLockout.assertNotLocked(Scope.PASSWORD, email, ip);
		} catch (ApiException exception) {
			recordLogin("locked");
			throw exception;
		}
		Optional<UserRow> found = userService.findByEmail(email.strip()).filter((user) -> !user.isDisabled());
		boolean matches = passwordEncoder.matches(password, found.map(UserRow::getPasswordHash).orElse(dummyHash));
		if (found.isEmpty() || !matches) {
			loginLockout.recordFailure(Scope.PASSWORD, email, ip);
			recordLogin("failure");
			if (shouldAuditFailure(email, ip)) {
				auditService.recordIndependently(AuditEvent.of(AuditAction.USER_LOGIN_FAILED)
					.actor(found.map(UserRow::getId).orElse(null), email.strip()).detail(AuditDetailKey.METHOD, "password"));
			}
			throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_credentials", "Invalid email or password");
		}
		loginLockout.reset(Scope.PASSWORD, email, ip);
		recordLogin("success");
		if (!found.get().isEmailVerified()) {
			throw new ApiException(HttpStatus.FORBIDDEN, "email_not_verified", "Verify your email to sign in");
		}
		return found.get();
	}

	private boolean shouldAuditFailure(String email, String ip) {
		int limit = properties.throttle().failedLoginAudits();
		Duration window = properties.lockout().window();
		boolean withinIpLimit = attemptThrottle.tryAcquire("login-failed-audit-ip", ip, limit, window);
		boolean withinEmailLimit = attemptThrottle.tryAcquire("login-failed-audit-email", email, limit, window);
		return withinIpLimit && withinEmailLimit;
	}

	private void recordLogin(String outcome) {
		meterRegistry.counter(MeterNames.AUTH_LOGINS, "outcome", outcome).increment();
	}
}
