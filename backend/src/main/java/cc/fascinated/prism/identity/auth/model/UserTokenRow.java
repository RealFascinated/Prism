package cc.fascinated.prism.identity.auth.model;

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
 * A row of {@code user_tokens}. Only the SHA-256 of the emailed token is stored.
 */
@Entity
@Table(name = "user_tokens")
@Getter
@NoArgsConstructor
public class UserTokenRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(name = "user_id", nullable = false)
	private UUID userId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private UserTokenKind kind;

	@Column(name = "token_hash", nullable = false)
	private byte[] tokenHash;

	@Column(name = "expires_at", nullable = false)
	private Instant expiresAt;

	@Column(name = "used_at")
	private Instant usedAt;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	public UserTokenRow(UUID userId, UserTokenKind kind, byte[] tokenHash, Instant now) {
		this.userId = userId;
		this.kind = kind;
		this.tokenHash = tokenHash;
		this.expiresAt = now.plus(kind.lifetime());
		this.createdAt = now;
	}

	public boolean isExpiredAt(Instant now) {
		return !expiresAt.isAfter(now);
	}
}
