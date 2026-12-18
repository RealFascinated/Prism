package cc.fascinated.prism.analytics.clickhouse.maintenance;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.command.CommandSettings;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Runs {@code ALTER ... DELETE}, {@code ALTER ... UPDATE} and lightweight {@code DELETE FROM} statements so they have
 * finished on every replica when the call returns, which the callers rely on to verify or follow up a change.
 */
@Component
public class ClickHouseMutations {

	private final Client client;

	public ClickHouseMutations(Client client) {
		this.client = client;
	}

	/**
	 * Runs one mutation and waits for it to finish.
	 *
	 * @param statement the statement; values go in as query parameters, never into the text
	 * @param parameters its query parameters
	 */
	public void run(String statement, Map<String, Object> parameters) {
		CommandSettings settings = new CommandSettings();
		settings.serverSetting("mutations_sync", "2");
		client.execute(statement, parameters, settings).join();
	}

	/**
	 * Runs one lightweight {@code DELETE FROM} and waits until it has finished ({@code lightweight_deletes_sync = 2}).
	 *
	 * @param statement the statement; values go in as query parameters, never into the text
	 * @param parameters its query parameters
	 */
	public void delete(String statement, Map<String, Object> parameters) {
		CommandSettings settings = new CommandSettings();
		settings.serverSetting("lightweight_deletes_sync", "2");
		client.execute(statement, parameters, settings).join();
	}
}
