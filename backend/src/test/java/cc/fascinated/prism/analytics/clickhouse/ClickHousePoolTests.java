package cc.fascinated.prism.analytics.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseConfiguration;
import cc.fascinated.prism.analytics.clickhouse.config.ClickHouseProperties;
import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.support.Await;
import cc.fascinated.prism.support.TestImages;
import cc.fascinated.prism.support.TestProperties;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.QuerySettings;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;

class ClickHousePoolTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE);
	private static final String HOLDER_QUERY_ID = "clickhouse-pool-holder";
	private static Client client;

	/**
	 * Reads {@code system.processes}, because the client under test has a single connection and cannot report on its own
	 * busy state while that connection is taken.
	 */
	private static Client observer;

	@BeforeAll
	static void startContainer() {
		CLICKHOUSE.start();
		ClickHouseProperties properties = TestProperties.clickHouse(CLICKHOUSE.getHttpUrl(), CLICKHOUSE.getUsername(),
			CLICKHOUSE.getPassword(), CLICKHOUSE.getDatabaseName(), 1, 1, Duration.ofMillis(300), "");
		client = ClickHouseConfiguration.build(properties, 1);
		observer = ClickHouseConfiguration.build(properties, 2);
	}

	@AfterAll
	static void stopContainer() {
		observer.close();
		client.close();
		CLICKHOUSE.stop();
	}

	@Test
	void exhaustedPoolFailsFastWithoutRetries() throws Exception {
		CompletableFuture<Void> holder = CompletableFuture.runAsync(
			() -> client.queryAll("SELECT sleep(2)", new QuerySettings().setQueryId(HOLDER_QUERY_ID)));
		Await.untilAsserted(() -> assertThat(holderIsRunning()).isTrue());
		long start = System.nanoTime();
		Throwable failure = null;
		try {
			client.queryAll("SELECT 1");
		} catch (RuntimeException exception) {
			failure = exception;
		}
		long elapsedMillis = Duration.ofNanos(System.nanoTime() - start).toMillis();
		holder.get();
		assertThat(failure).isNotNull();
		assertThat(ClickHouseFailures.isPoolExhausted(failure)).isTrue();
		assertThat(elapsedMillis).isLessThan(1000);
	}

	@Test
	void otherFailuresAreNotPoolExhaustion() {
		assertThat(ClickHouseFailures.isPoolExhausted(new RuntimeException("boom"))).isFalse();
		assertThatThrownBy(() -> client.queryAll("SELECT * FROM missing_table"))
			.satisfies((failure) -> assertThat(ClickHouseFailures.isPoolExhausted(failure)).isFalse());
	}

	private static boolean holderIsRunning() {
		return observer.queryAll("SELECT count() FROM system.processes WHERE query_id = '" + HOLDER_QUERY_ID + "'")
			.get(0).getLong(1) == 1;
	}
}
