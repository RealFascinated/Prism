package cc.fascinated.prism.identity.invite.model;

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
 * A row of {@code invites}. Only the SHA-256 of the emailed token is stored. An invite is open until it is accepted
 * or revoked; an open invite past its expiry stays listed so it can be resent.
 */
@Entity
@Table(name = "invites")
@Getter
@NoArgsConstructor
public class InviteRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(name = "org_id", nullable = false)
	private UUID orgId;

	@Column(nullable = false, columnDefinition = "citext")
	private String email;

	@Enumerated(EnumType.STRING)
	@Column(name = "org_role", nullable = false)
	private InviteRole orgRole;

	@Column(name = "token_hash", nullable = false)
	private byte[] tokenHash;

	@Column(name = "invited_by")
	private UUID invitedBy;

	@Column(name = "expires_at", nullable = false)
	private Instant expiresAt;

	@Column(name = "accepted_at")
	private Instant acceptedAt;

	@Column(name = "revoked_at")
	private Instant revokedAt;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	public InviteRow(UUID orgId, String email, InviteRole orgRole, byte[] tokenHash, UUID invitedBy, Instant expiresAt,
		Instant now) {
		this.orgId = orgId;
		this.email = email;
		this.orgRole = orgRole;
		this.tokenHash = tokenHash;
		this.invitedBy = invitedBy;
		this.expiresAt = expiresAt;
		this.createdAt = now;
	}

	public boolean isOpen() {
		return acceptedAt == null && revokedAt == null;
	}

	public boolean isExpiredAt(Instant now) {
		return !expiresAt.isAfter(now);
	}
}
