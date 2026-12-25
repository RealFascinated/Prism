package cc.fascinated.prism.analytics.clickhouse.write;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseMetrics;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.support.TestProperties;
import com.clickhouse.client.api.Client;
import com.clickhouse.data.ClickHouseFormat;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Runs the inserter against a stand-in server that answers its first insert late, to show the connection of an insert that
 * timed out is closed instead of reused.
 */
class ClickHouseInserterTests {

	@Test
	void regressionAnInsertThatTimedOutDoesNotBlockTheNextOneOnTheSameConnection() throws IOException {
		AtomicInteger requests = new AtomicInteger();
		CountDownLatch timedOut = new CountDownLatch(1);
		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", (exchange) -> {
			exchange.getRequestBody().readAllBytes();
			if (requests.incrementAndGet() == 1) {
				try {
					timedOut.await(10, TimeUnit.SECONDS);
				} catch (InterruptedException exception) {
					Thread.currentThread().interrupt();
				}
			}
			exchange.getResponseHeaders().add("X-ClickHouse-Summary", "{}");
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
		});
		server.setExecutor(Executors.newCachedThreadPool());
		server.start();
		try (Client client = new Client.Builder().addEndpoint("http://127.0.0.1:" + server.getAddress().getPort())
			.setUsername("default").setPassword("").setMaxConnections(1).setMaxRetries(0)
			.setConnectionRequestTimeout(300, ChronoUnit.MILLIS).build()) {
			ClickHouseInserter inserter = new ClickHouseInserter(client, new ClickHouseMetrics(new SimpleMeterRegistry()),
				TestProperties.clickHouse("http://unused", "default", "", "default", 1, 1, Duration.ofMillis(300), ""));
			List<EncodedRows> rows = List.of(new EncodedRows("{\"a\":1}\n".getBytes(), 8, 1));

			assertThatThrownBy(() -> inserter.insertGroup("t", ClickHouseFormat.JSONEachRow, List.of(), rows, ""))
				.isInstanceOf(ApiException.class);
			timedOut.countDown();
			inserter.insertGroup("t", ClickHouseFormat.JSONEachRow, List.of(), rows, "");

			assertThat(requests.get()).isEqualTo(2);
		} finally {
			server.stop(0);
		}
	}
}
