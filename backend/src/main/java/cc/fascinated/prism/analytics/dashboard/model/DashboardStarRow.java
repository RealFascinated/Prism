package cc.fascinated.prism.analytics.dashboard.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A row of {@code dashboard_stars}: one user's star on one dashboard.
 */
@Entity
@Table(name = "dashboard_stars")
@Getter
@NoArgsConstructor
public class DashboardStarRow {

	@EmbeddedId
	private DashboardStarId id;

	@Column(name = "created_at", nullable = false)
	private Instant createdAt;
}
