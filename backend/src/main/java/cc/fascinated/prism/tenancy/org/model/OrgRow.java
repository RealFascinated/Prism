package cc.fascinated.prism.tenancy.org.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.annotations.UuidGenerator;

/**
 * A row of {@code orgs}. The id is generated as a UUIDv7 by Hibernate, and the schema is owned by Flyway, so
 * Hibernate only validates this mapping against it. An org whose deletion was requested is invisible to every query
 * on this entity, so it behaves as not found everywhere until the background task removes the row.
 */
@Entity
@SQLRestriction("deletion_requested_at IS NULL")
@Table(name = "orgs")
@Getter
@NoArgsConstructor
public class OrgRow {

	@Id
	@UuidGenerator(style = UuidGenerator.Style.VERSION_7)
	private UUID id;

	@Column(nullable = false)
	private String slug;

	@Column(nullable = false)
	private String name;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;

	/** Set when deletion was requested; the row is hidden from all entity queries from then on. */
	@Column(name = "deletion_requested_at")
	private Instant deletionRequestedAt;

	/** Set for the one instance-owned org that holds Prism's own metrics; it has no members. */
	@Column(nullable = false)
	private boolean system;

	public OrgRow(String slug, String name, Instant now) {
		this.slug = slug;
		this.name = name;
		this.createdAt = now;
	}

	public void rename(String name) {
		this.name = name;
	}

	public void changeSlug(String slug) {
		this.slug = slug;
	}

	public void requestDeletion(Instant now) {
		this.deletionRequestedAt = now;
	}
}
