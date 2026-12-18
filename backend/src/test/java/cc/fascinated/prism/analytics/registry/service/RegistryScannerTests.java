package cc.fascinated.prism.analytics.registry.service;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.analytics.registry.service.RegistryScanner.ScannedEvent;
import cc.fascinated.prism.analytics.registry.service.RegistryScanner.ScannedProperty;
import cc.fascinated.prism.support.IntegrationTestBase;
import com.clickhouse.client.api.Client;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "prism.registry.scan-page-size=2")
class RegistryScannerTests extends IntegrationTestBase {

	@Autowired
	private Client client;
	@Autowired
	private RegistryScanner scanner;

	@Test
	void readsEveryRowWhenMoreThanOnePageExists() {
		UUID projectId = UUID.randomUUID();
		StringBuilder values = new StringBuilder();
		for (int index = 0; index < 5; index++) {
			values.append(index == 0 ? "" : ", ").append("('").append(projectId).append("', 'event_").append(index)
				.append("', now64(3), 30, '{\"k").append(index).append("\":1,\"shared\":\"x\"}')");
		}
		client.execute("INSERT INTO events (project_id, event_name, timestamp, retention_days, properties) VALUES "
			+ values).join();

		List<ScannedEvent> events = new ArrayList<>();
		scanner.scanEventNames(projectId, Instant.now().minusSeconds(3600), Instant.now(), events::addAll);
		List<ScannedProperty> properties = new ArrayList<>();
		scanner.scanProperties(projectId, Instant.now().minusSeconds(3600), Instant.now(), properties::addAll);

		assertThat(events).extracting(ScannedEvent::eventName)
			.containsExactly("event_0", "event_1", "event_2", "event_3", "event_4");
		assertThat(properties).hasSize(10);
		assertThat(properties).extracting(ScannedProperty::key).contains("k0", "k4", "shared");
	}

	@Test
	void regressionNamesAndPropertiesUseTheSameReceiptWindow() {
		UUID projectId = UUID.randomUUID();
		client.execute("INSERT INTO events (project_id, event_name, timestamp, received_at, retention_days, properties) VALUES ('"
			+ projectId + "', 'old_event', now64(3), now64(3) - INTERVAL 2 HOUR, 30, '{\"old_key\":1}')").join();
		client.execute("INSERT INTO events (project_id, event_name, timestamp, received_at, retention_days, properties) VALUES ('"
			+ projectId + "', 'new_event', now64(3), now64(3), 30, '{\"new_key\":1}')").join();
		client.execute("INSERT INTO events (project_id, event_name, timestamp, received_at, retention_days, properties) VALUES ('"
			+ projectId + "', 'future_event', now64(3), now64(3) + INTERVAL 2 HOUR, 30, '{\"future_key\":1}')").join();

		Instant now = Instant.now();
		Instant since = now.minusSeconds(3600);
		Instant through = now.plusSeconds(3600);
		List<ScannedEvent> events = new ArrayList<>();
		scanner.scanEventNames(projectId, since, through, events::addAll);
		List<ScannedProperty> properties = new ArrayList<>();
		scanner.scanProperties(projectId, since, through, properties::addAll);

		assertThat(events).extracting(ScannedEvent::eventName).containsExactly("new_event");
		assertThat(properties).extracting(ScannedProperty::key).containsExactly("new_key");
	}
}
