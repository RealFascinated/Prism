package cc.fascinated.prism.identity.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.UuidGenerator;

/**
 * A row of {@code users}. The id is generated as a UUIDv7 by Hibernate, and the schema is owned by Flyway, so
 * Hibernate only validates this mapping against it.
 */
@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor
public class UserRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(nullable = false, columnDefinition = "citext")
	private String email;

	@Column(name = "email_verified_at")
	private Instant emailVerifiedAt;

	@Column(name = "password_hash", nullable = false)
	private String passwordHash;

	@Column(name = "display_name", nullable = false)
	private String displayName;

	@Column(name = "totp_secret_encrypted")
	private byte[] totpSecretEncrypted;

	@Column(name = "totp_enabled_at")
	private Instant totpEnabledAt;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "updated_at", nullable = false)
	private Instant updatedAt;

	@Column(name = "disabled_at")
	private Instant disabledAt;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private UserRole role;

	public UserRow(String email, String passwordHash, String displayName, UserRole role, Instant emailVerifiedAt,
		Instant now) {
		this.email = email;
		this.passwordHash = passwordHash;
		this.displayName = displayName;
		this.role = role;
		this.emailVerifiedAt = emailVerifiedAt;
		this.createdAt = now;
		this.updatedAt = now;
	}

	public boolean isDisabled() {
		return disabledAt != null;
	}

	public boolean isEmailVerified() {
		return emailVerifiedAt != null;
	}

	/**
	 * Marks the address as proven; an address that is already verified keeps its original time.
	 *
	 * @param now the current time
	 */
	public void verifyEmail(Instant now) {
		if (emailVerifiedAt == null) {
			emailVerifiedAt = now;
			updatedAt = now;
		}
	}

	/**
	 * Replaces the password hash.
	 *
	 * @param newPasswordHash the encoded new password
	 * @param now the current time
	 */
	public void changePasswordHash(String newPasswordHash, Instant now) {
		passwordHash = newPasswordHash;
		updatedAt = now;
	}

	public boolean isTwoFactorEnabled() {
		return totpEnabledAt != null;
	}

	/**
	 * Stores a freshly generated secret that is not active until a code from it is confirmed. Any earlier pending
	 * secret is replaced.
	 *
	 * @param encryptedSecret the encrypted secret
	 * @param now the current time
	 */
	public void beginTwoFactorSetup(byte[] encryptedSecret, Instant now) {
		totpSecretEncrypted = encryptedSecret;
		updatedAt = now;
	}

	/**
	 * Activates the pending secret.
	 *
	 * @param now the current time
	 */
	public void enableTwoFactor(Instant now) {
		totpEnabledAt = now;
		updatedAt = now;
	}

	/**
	 * Removes the secret and turns 2FA off. The replay counter is not mapped here; callers clear it with
	 * {@code UserRepository#resetTotpCounter}.
	 *
	 * @param now the current time
	 */
	public void disableTwoFactor(Instant now) {
		totpSecretEncrypted = null;
		totpEnabledAt = null;
		updatedAt = now;
	}
}
