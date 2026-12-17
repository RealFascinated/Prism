package cc.fascinated.prism.analytics.game.minecraft.server.repository;

import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerId;
import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerRow;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Reads {@code minecraft_servers}. Every query is scoped by project, so a name is only ever matched inside the project
 * that sent it.
 */
public interface MinecraftServerRepository extends JpaRepository<MinecraftServerRow, MinecraftServerId> {

	/**
	 * Lists the IDs of a project's servers linked to a proxy backend name. Archived servers are included so that their
	 * history stays attributed.
	 *
	 * @param projectId the project
	 * @param proxyBackend the backend name the proxy uses
	 * @return the matching server IDs, empty when none is linked to the name
	 */
	@Query("SELECT s.id.id FROM MinecraftServerRow s WHERE s.id.projectId = :projectId AND s.proxyBackend = :proxyBackend")
	List<UUID> findIdsByProxyBackend(@Param("projectId") UUID projectId, @Param("proxyBackend") String proxyBackend);
}
