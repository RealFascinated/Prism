package cc.fascinated.prism.platform.mail;

/**
 * The emails Prism sends. Each has a subject here and a text and an HTML body under {@code resources/mail/}, named
 * after {@link #resourceName}. Bodies may use {@code {{name}}}, {@code {{link}}}, {@code {{expiresIn}}}, and for invites {@code {{inviter}}} and
 * {@code {{org}}}.
 */
public enum MailTemplate {

	EMAIL_VERIFICATION("email-verification", "Verify your email for Prism"),
	PASSWORD_RESET("password-reset", "Reset your Prism password"),
	PASSWORD_CHANGED("password-changed", "Your Prism password was changed"),
	TWO_FACTOR_ENABLED("two-factor-enabled", "Two-factor authentication was turned on for your Prism account"),
	TWO_FACTOR_DISABLED("two-factor-disabled", "Two-factor authentication was turned off for your Prism account"),
	INVITE("invite", "You're invited to join an organisation on Prism");

	private final String resourceName;
	private final String subject;

	MailTemplate(String resourceName, String subject) {
		this.resourceName = resourceName;
		this.subject = subject;
	}

	public String resourceName() {
		return resourceName;
	}

	public String subject() {
		return subject;
	}
}
