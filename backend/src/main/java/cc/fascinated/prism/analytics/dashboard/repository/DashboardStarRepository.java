package cc.fascinated.prism.analytics.dashboard.repository;

import cc.fascinated.prism.analytics.dashboard.model.DashboardStarId;
import cc.fascinated.prism.analytics.dashboard.model.DashboardStarRow;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface DashboardStarRepository extends JpaRepository<DashboardStarRow, DashboardStarId> {

	/**
	 * Stars a dashboard for a user; starring twice changes nothing.
	 *
	 * @param dashboardId the dashboard
	 * @param userId the user
	 * @param now the star time
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = """
		INSERT INTO dashboard_stars (dashboard_id, user_id, created_at) VALUES (:dashboardId, :userId, :now)
		ON CONFLICT DO NOTHING""")
	void star(UUID dashboardId, UUID userId, Instant now);

	/**
	 * Removes a user's star; removing a missing star changes nothing.
	 *
	 * @param dashboardId the dashboard
	 * @param userId the user
	 */
	@Transactional
	@Modifying
	@Query(nativeQuery = true, value = "DELETE FROM dashboard_stars WHERE dashboard_id = :dashboardId AND user_id = :userId")
	void unstar(UUID dashboardId, UUID userId);
}
