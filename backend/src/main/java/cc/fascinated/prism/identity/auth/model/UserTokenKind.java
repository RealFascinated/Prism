package cc.fascinated.prism.identity.auth.model;

import java.time.Duration;

/**
 * The single-use tokens (emailed links and the login second-step challenge), with how long each stays valid. Names match the {@code kind} check constraint of
 * {@code user_tokens}.
 */
public enum UserTokenKind {

	EMAIL_VERIFICATION(Duration.ofHours(24)),
	PASSWORD_RESET(Duration.ofHours(1)),
	TWO_FACTOR_CHALLENGE(Duration.ofMinutes(5));

	private final Duration lifetime;

	UserTokenKind(Duration lifetime) {
		this.lifetime = lifetime;
	}

	public Duration lifetime() {
		return lifetime;
	}
}
