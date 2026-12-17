package cc.fascinated.prism.analytics.game.minecraft.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.support.IntegrationTestBase;
import cc.fascinated.prism.support.ProjectFixtures;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Checks the V13 migration: a registered server and its proxy link survive the rename, and the constraints and the
 * lookup index keep their game-prefixed names and still enforce the link. The check runs in a transaction that is rolled
 * back, so the shared test schema is left as it was.
 */
class MinecraftServerMigrationTests extends IntegrationTestBase {

	/**
	 * Restores the V10 names of the table, its constraints and its index, so the V13 migration runs against a registry
	 * that already holds rows.
	 */
	private static final String RESTORE_V10_SHAPE = """
		ALTER TABLE minecraft_servers RENAME TO servers;
		ALTER TABLE servers RENAME CONSTRAINT minecraft_servers_pkey TO servers_pkey;
		ALTER TABLE servers RENAME CONSTRAINT minecraft_servers_project_id_fkey TO servers_project_id_fkey;
		ALTER TABLE servers RENAME CONSTRAINT minecraft_servers_name_check TO servers_name_check;
		ALTER TABLE servers RENAME CONSTRAINT minecraft_servers_revision_check TO servers_revision_check;
		ALTER TABLE servers RENAME CONSTRAINT minecraft_servers_proxy_link_check TO servers_proxy_link_check;
		ALTER TABLE servers RENAME CONSTRAINT minecraft_servers_proxy_backend_check TO servers_proxy_backend_check;
		ALTER TABLE servers RENAME CONSTRAINT minecraft_servers_project_id_proxy_id_proxy_backend_key
			TO servers_project_id_proxy_id_proxy_backend_key;
		ALTER INDEX minecraft_servers_project_id_proxy_backend_idx RENAME TO servers_project_id_proxy_backend_idx;
		""";

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Test
	void renameKeepsTheRowLinkAndConstraints() throws Exception {
		String migration = new ClassPathResource("db/migration/postgres/V13__rename_minecraft_servers.sql")
			.getContentAsString(StandardCharsets.UTF_8);

		new TransactionTemplate(transactionManager).executeWithoutResult((status) -> {
			status.setRollbackOnly();
			UUID projectId = ProjectFixtures.seedProject(jdbcTemplate, 90, false);
			UUID serverId = UUID.randomUUID();
			UUID proxyId = UUID.randomUUID();
			jdbcTemplate.update("INSERT INTO minecraft_servers (project_id, id, name, software, plugin_version, "
				+ "game_version, first_seen, last_seen, proxy_id, proxy_backend) "
				+ "VALUES (?, ?, 'lobby', 'paper', '1.0.0', '1.21.4', now(), now(), ?, 'lobby')", projectId, serverId,
				proxyId);
			jdbcTemplate.execute(RESTORE_V10_SHAPE);
			jdbcTemplate.execute(migration);

			assertThat(jdbcTemplate.queryForObject("SELECT to_regclass('servers') IS NULL", Boolean.class)).isTrue();
			Map<String, Object> row = jdbcTemplate.queryForMap("SELECT name, proxy_id, proxy_backend "
				+ "FROM minecraft_servers WHERE project_id = ? AND id = ?", projectId, serverId);
			assertThat(row).containsEntry("name", "lobby").containsEntry("proxy_id", proxyId)
				.containsEntry("proxy_backend", "lobby");

			List<String> constraintNames = jdbcTemplate.queryForList("SELECT conname FROM pg_constraint "
				+ "WHERE conrelid = 'minecraft_servers'::regclass", String.class);
			assertThat(constraintNames).contains("minecraft_servers_pkey", "minecraft_servers_project_id_fkey",
				"minecraft_servers_name_check", "minecraft_servers_revision_check",
				"minecraft_servers_proxy_link_check", "minecraft_servers_proxy_backend_check",
				"minecraft_servers_project_id_proxy_id_proxy_backend_key");

			List<String> indexNames = jdbcTemplate.queryForList("SELECT indexname FROM pg_indexes "
				+ "WHERE tablename = 'minecraft_servers'", String.class);
			assertThat(indexNames).contains("minecraft_servers_project_id_proxy_backend_idx");

			// Last, because a violation aborts the transaction.
			assertThatThrownBy(() -> jdbcTemplate.update("INSERT INTO minecraft_servers (project_id, id, name, "
				+ "software, plugin_version, first_seen, last_seen, proxy_id, proxy_backend) "
				+ "VALUES (?, ?, 'lobby-copy', 'paper', '1.0.0', now(), now(), ?, 'lobby')", projectId,
				UUID.randomUUID(), proxyId)).isInstanceOf(DataIntegrityViolationException.class);
		});
	}
}
