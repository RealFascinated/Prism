package cc.fascinated.prism.analytics.dashboard.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.UUID;

@Embeddable
public record DashboardStarId(
	@Column(name = "dashboard_id") UUID dashboardId,
	@Column(name = "user_id") UUID userId) implements Serializable {
}
