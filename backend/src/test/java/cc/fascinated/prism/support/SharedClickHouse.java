package cc.fascinated.prism.support;

import org.testcontainers.clickhouse.ClickHouseContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The ClickHouse servers one test JVM shares. Each is started the first time a test asks for it and reused until the
 * JVM exits, so no test class pays for its own container.
 */
public final class SharedClickHouse {

	private static final ClickHouseContainer PLAIN = new ClickHouseContainer(TestImages.CLICKHOUSE);
	private static final ClickHouseContainer TIERED = new ClickHouseContainer(TestImages.CLICKHOUSE)
		.withCopyFileToContainer(MountableFile.forClasspathResource("clickhouse/tiered-storage.xml"),
			"/etc/clickhouse-server/config.d/tiered-storage.xml");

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
