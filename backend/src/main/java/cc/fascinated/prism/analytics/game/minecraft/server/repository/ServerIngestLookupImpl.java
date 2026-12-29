package cc.fascinated.prism.analytics.game.minecraft.server.repository;

import cc.fascinated.prism.analytics.game.minecraft.server.model.MinecraftServerDeletionState;
import cc.fascinated.prism.analytics.game.minecraft.server.model.ServerIngestState;
import java.sql.PreparedStatement;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

class ServerIngestLookupImpl implements ServerIngestLookup {

	private final JdbcTemplate jdbcTemplate;

	ServerIngestLookupImpl(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@Override
	public List<ServerIngestState> findIngestStates(UUID projectId, Collection<UUID> serverIds) {
		return jdbcTemplate.query((connection) -> {
			PreparedStatement statement = connection.prepareStatement("SELECT id, deletion_state, "
				+ "archived_at IS NOT NULL FROM minecraft_servers WHERE project_id = ? AND id = ANY (?)");
			statement.setObject(1, projectId);
			statement.setArray(2, connection.createArrayOf("uuid", serverIds.toArray()));
			return statement;
		}, (row, index) -> new ServerIngestState(row.getObject(1, UUID.class),
			MinecraftServerDeletionState.valueOf(row.getString(2)), row.getBoolean(3)));
	}
}
