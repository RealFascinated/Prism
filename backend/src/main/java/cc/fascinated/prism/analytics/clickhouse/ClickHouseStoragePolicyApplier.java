package cc.fascinated.prism.analytics.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Switches the raw events table to the storage policy named by {@code prism.clickhouse.storage-policy}, so old parts
 * can move to cheaper disks. The policy and its disks are defined in the ClickHouse server config, never by Prism. Only
 * the events table is touched; the rollup and other tables stay on the default policy. The step is idempotent: a table
 * that already uses the policy is left alone.
 */
public class ClickHouseStoragePolicyApplier {

	static final String EVENTS_TABLE = "events";

	private static final Logger LOGGER = LoggerFactory.getLogger(ClickHouseStoragePolicyApplier.class);
	private static final Pattern SAFE_IDENTIFIER = Pattern.compile("[A-Za-z0-9_]+");

	private final Client client;
	private final String storagePolicy;

	/**
	 * Creates the applier.
	 *
	 * @param client        the client to run statements on, with the Prism database as default
	 * @param storagePolicy policy name; empty disables the step
	 */
	public ClickHouseStoragePolicyApplier(Client client, String storagePolicy) {
		this.client = client;
		this.storagePolicy = storagePolicy;
	}

	/**
	 * Applies the policy to the events table when one is configured and the table does not use it yet.
	 *
	 * @throws IllegalStateException if the name is invalid, the policy does not exist on the server, or ClickHouse
	 *                               refuses the switch
	 */
	public void apply() {
		if (storagePolicy == null || storagePolicy.isEmpty()) {
			return;
		}
		if (!SAFE_IDENTIFIER.matcher(storagePolicy).matches()) {
			throw new IllegalStateException("Invalid prism.clickhouse.storage-policy '" + storagePolicy
				+ "': use only letters, digits and underscores");
		}
		List<GenericRecord> tables = client.queryAll("SELECT storage_policy FROM system.tables "
			+ "WHERE database = currentDatabase() AND name = {table:String}", Map.of("table", EVENTS_TABLE));
		if (tables.isEmpty()) {
			throw new IllegalStateException("Cannot apply the ClickHouse storage policy '" + storagePolicy
				+ "': the table '" + EVENTS_TABLE + "' does not exist");
		}
		if (storagePolicy.equals(tables.get(0).getString("storage_policy"))) {
			return;
		}
		List<GenericRecord> policies = client.queryAll("SELECT count() AS found FROM system.storage_policies "
			+ "WHERE policy_name = {policy:String}", Map.of("policy", storagePolicy));
		if (policies.get(0).getLong("found") == 0) {
			throw new IllegalStateException("The ClickHouse storage policy '" + storagePolicy
				+ "' is not defined on the server. Add it to the ClickHouse config or clear prism.clickhouse.storage-policy");
		}
		try {
			client.execute("ALTER TABLE {table:Identifier} MODIFY SETTING storage_policy = '" + storagePolicy + "'",
				Map.of("table", EVENTS_TABLE)).join();
		} catch (Exception exception) {
			throw new IllegalStateException("ClickHouse refused the storage policy '" + storagePolicy
				+ "'; it must keep the volume the events table already uses (the built-in one is named 'default'): "
				+ exception.getMessage(), exception);
		}
		LOGGER.info("Switched the ClickHouse events table to the storage policy '{}'", storagePolicy);
	}
}
