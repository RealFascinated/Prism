package cc.fascinated.prism.analytics.clickhouse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.support.TestImages;
import com.clickhouse.client.api.Client;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.clickhouse.ClickHouseContainer;

class ClickHousePoolTests {

	private static final ClickHouseContainer CLICKHOUSE = new ClickHouseContainer(TestImages.CLICKHOUSE);
	private static Client client;

	@BeforeAll
	static void startContainer() {
		CLICKHOUSE.start();
		ClickHouseProperties properties = new ClickHouseProperties(CLICKHOUSE.getHttpUrl(), CLICKHOUSE.getUsername(),
			CLICKHOUSE.getPassword(), CLICKHOUSE.getDatabaseName(), 1, 1, Duration.ofSeconds(5),
			Duration.ofSeconds(30), Duration.ofMillis(300), Duration.ofSeconds(1), "");
		client = ClickHouseConfiguration.build(properties, 1);
	}

	@AfterAll
	static void stopContainer() {
		client.close();
		CLICKHOUSE.stop();
	}

	@Test
	void defaultsAreSizedForVirtualThreadIngest() {
		ClickHouseProperties defaults = new ClickHouseProperties("u", "u", "p", "d", 1024, 16, Duration.ofSeconds(5),
			Duration.ofSeconds(30), Duration.ofSeconds(1), Duration.ofSeconds(1), "");
		assertThat(defaults.ingestMaxConnections()).isGreaterThan(defaults.queryMaxConnections());
	}

	@Test
	void exhaustedPoolFailsFastWithoutRetries() throws Exception {
		CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> client.queryAll("SELECT sleep(2)"));
		Thread.sleep(500);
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
}
