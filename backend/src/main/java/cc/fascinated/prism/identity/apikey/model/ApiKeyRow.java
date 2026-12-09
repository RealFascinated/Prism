package cc.fascinated.prism.identity.apikey.model;

import cc.fascinated.prism.tenancy.project.model.ProjectRow;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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
 * A row of {@code api_keys}. Only the SHA-256 of the key is stored.
 */
@Entity
@Table(name = "api_keys")
@Getter
@NoArgsConstructor
public class ApiKeyRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "project_id", nullable = false)
	private ProjectRow project;

	@Column(nullable = false)
	private String name;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private ApiKeyKind kind;

	@Column(name = "key_prefix", nullable = false)
	private String keyPrefix;

	@Column(name = "key_hash", nullable = false)
	private byte[] keyHash;

	/** PUBLIC keys only: the origins allowed to use the key and to pass the ingest CORS preflight. */
	@JdbcTypeCode(SqlTypes.ARRAY)
	@Column(name = "allowed_origins", nullable = false, columnDefinition = "text[]")
	private List<String> allowedOrigins = new ArrayList<>();

	@Column(name = "created_by")
	private UUID createdBy;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	@Column(name = "last_used_at")
	private Instant lastUsedAt;

	@Column(name = "revoked_at")
	private Instant revokedAt;

	public ApiKeyRow(ProjectRow project, String name, ApiKeyKind kind, String keyPrefix, byte[] keyHash,
		List<String> allowedOrigins, UUID createdBy, Instant now) {
		this.project = project;
		this.name = name;
		this.kind = kind;
		this.keyPrefix = keyPrefix;
		this.keyHash = keyHash;
		this.allowedOrigins = new ArrayList<>(allowedOrigins);
		this.createdBy = createdBy;
		this.createdAt = now;
	}

	public boolean isRevoked() {
		return revokedAt != null;
	}

	public void revoke(Instant now) {
		this.revokedAt = now;
	}
}
