package cc.fascinated.prism.analytics.catalog.repository;

import cc.fascinated.prism.analytics.catalog.model.ServerId;
import cc.fascinated.prism.analytics.catalog.model.ServerRow;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Reads {@code servers}. Every query is scoped by project, so a name is only ever matched inside the project that
 * sent it.
 */
public interface ServerRepository extends JpaRepository<ServerRow, ServerId> {

	/**
	 * Lists the IDs of a project's servers linked to a proxy backend name. Archived servers are included so that their
	 * history stays attributed.
	 *
	 * @param projectId the project
	 * @param proxyBackend the backend name the proxy uses
	 * @return the matching server IDs, empty when none is linked to the name
	 */
	@Query("SELECT s.id.id FROM ServerRow s WHERE s.id.projectId = :projectId AND s.proxyBackend = :proxyBackend")
	List<UUID> findIdsByProxyBackend(@Param("projectId") UUID projectId, @Param("proxyBackend") String proxyBackend);
}
