package cc.fascinated.prism.analytics.clickhouse.read;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseQuerySettings;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.QueryResponse;
import com.clickhouse.client.api.query.QuerySettings;
import com.clickhouse.data.ClickHouseFormat;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

/**
 * Runs the engine's own reads and hands every row to a consumer as it arrives.
 */
@Component
public class RowBinaryQueries {

	private final Client client;

	public RowBinaryQueries(Client client) {
		this.client = client;
	}

	/**
	 * Runs a statement that reads a lot and is not run again soon. It passes by the cache of uncompressed blocks, which
	 * would otherwise lose what the pages read again and again.
	 *
	 * @param sql        the statement, without a format
	 * @param parameters the values of its parameters
	 * @param row        called once per row and reads every selected column
	 */
	@SuppressWarnings("try")
	public void forEach(String sql, Map<String, Object> parameters, Consumer<RowBinaryReader> row) {
		QuerySettings settings = ClickHouseQuerySettings.withoutStatistics().serverSetting("wait_end_of_query", "1")
			.serverSetting("use_uncompressed_cache", "0").setFormat(ClickHouseFormat.RowBinary);
		try (QueryResponse response = client.query(sql, parameters, settings).get()) {
			RowBinaryReader reader = new RowBinaryReader(response.getInputStream());
			while (reader.hasNext()) {
				row.accept(reader);
			}
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The read was interrupted", exception);
		} catch (RuntimeException exception) {
			throw exception;
		} catch (Exception exception) {
			throw new IllegalStateException("Stored rows could not be read", exception);
		}
	}
}
