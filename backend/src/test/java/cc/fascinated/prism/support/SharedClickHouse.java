package cc.fascinated.prism.support;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;
import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The ClickHouse servers one test JVM shares. Each is started the first time a test asks for it and reused until the
 * JVM exits, so no test class pays for its own container.
 */
public final class SharedClickHouse {

	/**
	 * Goes between the column list and {@code VALUES} of a seeding insert. The server buffers inserts by default and
	 * answers only when the buffer flushes, which costs about 60 ms per statement and dominates tests that write many
	 * rows one at a time.
	 */
	public static final String SYNCHRONOUS_INSERT = "SETTINGS async_insert = 0 ";

	private static final ClickHouseContainer PLAIN = create();
	private static final ClickHouseContainer TIERED = create()
		.withCopyFileToContainer(MountableFile.forClasspathResource("clickhouse/tiered-storage.xml"),
			"/etc/clickhouse-server/config.d/tiered-storage.xml");

	/**
	 * Creates a server, not yet started, with the system logs no test reads turned off and the query log flushed often.
	 *
	 * @return the new server, for a test that cannot share one; the caller starts and stops it
	 */
	public static ClickHouseContainer create() {
		return new ClickHouseContainer(TestImages.CLICKHOUSE)
			.withCopyFileToContainer(MountableFile.forClasspathResource("clickhouse/test-server.xml"),
				"/etc/clickhouse-server/config.d/test-server.xml");
	}

	/**
	 * The default server.
	 *
	 * @return the running server
	 */
	public static ClickHouseContainer plain() {
		PLAIN.start();
		return PLAIN;
	}

	/**
	 * Writes every row the default server has accepted into its async insert buffer, so a test that sent metric points
	 * can read them back. Production acknowledges metrics before this happens.
	 */
	public static void flushAsyncInserts() throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(PLAIN.getHttpUrl()))
			.header("Authorization", "Basic " + Base64.getEncoder()
				.encodeToString((PLAIN.getUsername() + ":" + PLAIN.getPassword()).getBytes()))
			.POST(HttpRequest.BodyPublishers.ofString("SYSTEM FLUSH ASYNC INSERT QUEUE")).build();
		HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
		if (response.statusCode() != 200) {
			throw new IOException("Flushing the async insert queue failed: " + response.body());
		}
	}

	/**
	 * A server with the {@code prism_tiered} storage policy configured.
	 *
	 * @return the running server
	 */
	public static ClickHouseContainer tiered() {
		TIERED.start();
		return TIERED;
	}

	/**
	 * The default server, not yet started, so a caller can start it together with other containers.
	 *
	 * @return the server, running or not
	 */
	static ClickHouseContainer plainUnstarted() {
		return PLAIN;
	}
}
