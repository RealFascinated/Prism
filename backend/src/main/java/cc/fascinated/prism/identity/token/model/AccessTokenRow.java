package cc.fascinated.prism.identity.token.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * A row of {@code access_tokens}. Only the SHA-256 of the token is stored.
 */
@Entity
@Table(name = "access_tokens")
@Getter
@NoArgsConstructor
public class AccessTokenRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(name = "user_id", nullable = false)
	private UUID userId;

	@Column(nullable = false)
	private String name;

	@Column(name = "token_prefix", nullable = false)
	private String tokenPrefix;

	@Column(name = "token_hash", nullable = false)
	private String tokenHash;

	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(nullable = false, columnDefinition = "text[]")
	private List<String> scopes = new ArrayList<>();

	/** {@code null} means every project the user can access. */
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "project_ids", columnDefinition = "uuid[]")
	private List<UUID> projectIds;

	@Column(name = "expires_at")
	private Instant expiresAt;

	@Column(name = "last_used_at")
	private Instant lastUsedAt;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	public AccessTokenRow(UUID userId, String name, String tokenPrefix, String tokenHash, List<String> scopes,
		List<UUID> projectIds, Instant expiresAt, Instant now) {
		this.userId = userId;
		this.name = name;
		this.tokenPrefix = tokenPrefix;
		this.tokenHash = tokenHash;
		this.scopes = new ArrayList<>(scopes);
		this.projectIds = projectIds == null ? null : new ArrayList<>(projectIds);
		this.expiresAt = expiresAt;
		this.createdAt = now;
	}

	public boolean isExpired(Instant now) {
		return expiresAt != null && !expiresAt.isAfter(now);
	}
}
