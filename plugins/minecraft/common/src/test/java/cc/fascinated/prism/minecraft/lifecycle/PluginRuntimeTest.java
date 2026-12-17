package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.status.PluginStatus;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class PluginRuntimeTest {

	private static final String SERVER_ID = PluginHarness.SERVER_ID;
	private static final String API_KEY = PluginHarness.API_KEY;
	private static final String PLAYER_NAME = PluginHarness.PLAYER_NAME;
	private static final String CLIENT_ADDRESS = PluginHarness.CLIENT_ADDRESS;

	private PluginHarness harness;

	@BeforeEach
	void setUp() {
		harness = new PluginHarness();
	}

	@Test
	void testEnableRegistersConfiguredIdentityAndName() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		PluginHarness.FakeDestination destination = harness.destinations.get(0);
		Assertions.assertEquals(1, destination.registrations.size());
		Assertions.assertEquals(SERVER_ID, destination.registrations.get(0).identity().id().toString());
		Assertions.assertEquals("Survival", destination.registrations.get(0).name());
		Assertions.assertTrue(harness.runtime.status().exportsEnabled());
		Assertions.assertTrue(harness.runtime.status().faults().isEmpty());
		Assertions.assertEquals(Duration.ofMinutes(5), harness.scheduler.interval);
	}

	@Test
	void testEnableTwiceAddsNoDuplicateTimer() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		harness.runtime.enable();

		Assertions.assertEquals(1, harness.scheduler.scheduleCount);
	}

	@Test
	void testRenameKeepsIdentityAndConnection() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		harness.configFile.replaceText(PluginHarness.configText("Lobby", SERVER_ID));
		harness.runtime.reload();

		Assertions.assertEquals(1, harness.destinations.size());
		Assertions.assertEquals(2, harness.destinations.get(0).registrations.size());
		ServerRegistration renamed = harness.destinations.get(0).registrations.get(1);
		Assertions.assertEquals("Lobby", renamed.name());
		Assertions.assertEquals(SERVER_ID, renamed.identity().id().toString());
		Assertions.assertFalse(harness.destinations.get(0).closed);
	}

	@Test
	void testChangedKeyOpensNewConnectionAndClosesOld() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID, "rotated-key-value"));
		harness.runtime.reload();

		Assertions.assertEquals(2, harness.destinations.size());
		Assertions.assertTrue(harness.destinations.get(0).closed);
		Assertions.assertEquals(1, harness.destinations.get(1).registrations.size());
	}

	@Test
	void testOldKeyIsolationKeepsEntriesOnTheirOwnConnection() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		Assertions.assertTrue(harness.runtime.reportJoin(PluginHarness.proxyJoin(UUID.randomUUID(), null)));

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID, "rotated-key-value"));
		harness.runtime.reload();
		Assertions.assertTrue(harness.runtime.reportJoin(PluginHarness.proxyJoin(UUID.randomUUID(), null)));

		Assertions.assertEquals(1, harness.destinations.get(0).points.size());
		Assertions.assertEquals(1, harness.destinations.get(1).points.size());
		Assertions.assertTrue(harness.destinations.get(0).closed);
	}

	@Test
	void testEntryIsNeverResentAfterTargetChange() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		var join = PluginHarness.proxyJoin(UUID.randomUUID(), null);
		Assertions.assertTrue(harness.runtime.reportJoin(join));

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID, "rotated-key-value"));
		harness.runtime.reload();

		Assertions.assertFalse(harness.runtime.reportJoin(join));
		Assertions.assertTrue(harness.destinations.get(1).points.isEmpty());
	}

	@Test
	void testRegistrationRetriesOnTimerAndResumesExports() {
		harness.failNextRegistrationsWith(ConnectionState.UNREACHABLE);
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		PluginStatus failed = harness.runtime.status();
		Assertions.assertFalse(failed.exportsEnabled());
		Assertions.assertEquals(PluginFault.Kind.UNREACHABLE, failed.faults().get(0).kind());
		Assertions.assertNull(failed.lastRegisteredAt());

		harness.destinations.get(0).responder = PluginHarness.FakeDestination::accepted;
		harness.scheduler.fire();

		PluginStatus recovered = harness.runtime.status();
		Assertions.assertTrue(recovered.exportsEnabled());
		Assertions.assertTrue(recovered.faults().isEmpty());
		Assertions.assertNotNull(recovered.lastRegisteredAt());
		Assertions.assertEquals(PluginFault.Kind.UNREACHABLE, recovered.lastFault().kind());
		Assertions.assertEquals(2, harness.destinations.get(0).registrations.size());
	}

	@Test
	void testClonedConfigIsRejectedWithoutRegeneratingId() {
		harness.rejectNextRegistrationsWith(ConnectionState.OK);
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		PluginStatus status = harness.runtime.status();
		Assertions.assertFalse(status.exportsEnabled());
		Assertions.assertEquals(PluginFault.Kind.REJECTED, status.faults().get(0).kind());
		Assertions.assertEquals(SERVER_ID, harness.destinations.get(0).registrations.get(0).identity().id().toString());
		Assertions.assertTrue(harness.configFile.currentText().contains("id: \"" + SERVER_ID + "\""));
		Assertions.assertEquals(0, harness.configFile.writeCount());
	}

	@Test
	void testUnauthorizedFaultNamesTheKey() {
		harness.rejectNextRegistrationsWith(ConnectionState.UNAUTHORIZED);
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		PluginFault fault = harness.runtime.status().faults().get(0);
		Assertions.assertEquals(PluginFault.Kind.UNAUTHORIZED, fault.kind());
		Assertions.assertEquals("prism.api-key", fault.setting());
	}

	@Test
	void testInvalidConfigNeverRegisters() {
		String invalid = PluginHarness.configText("Survival", SERVER_ID).replace("https://analytics.example.com/api", "ftp://analytics.example.com/api");
		harness.start(invalid);

		Assertions.assertTrue(harness.destinations.isEmpty());
		PluginStatus status = harness.runtime.status();
		Assertions.assertFalse(status.exportsEnabled());
		Assertions.assertEquals("prism.url", status.faults().get(0).setting());
	}

	@Test
	void testInvalidSettingsQuiesceAndValidSettingsResume() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID).replace("https://analytics.example.com/api", "ftp://analytics.example.com/api"));
		harness.runtime.reload();

		Assertions.assertTrue(harness.destinations.get(0).closed);
		Assertions.assertFalse(harness.runtime.reportJoin(PluginHarness.proxyJoin(UUID.randomUUID(), null)));
		Assertions.assertFalse(harness.runtime.status().exportsEnabled());

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID));
		harness.runtime.reload();

		Assertions.assertEquals(2, harness.destinations.size());
		Assertions.assertTrue(harness.runtime.status().exportsEnabled());
	}

	@Test
	void testEntryReporterNeverResendsAnExistingConnection() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		var join = PluginHarness.proxyJoin(UUID.randomUUID(), CLIENT_ADDRESS);

		Assertions.assertTrue(harness.runtime.reportJoin(join));
		Assertions.assertFalse(harness.runtime.reportJoin(join));

		PluginHarness.FakeDestination destination = harness.destinations.get(0);
		Assertions.assertEquals(1, destination.points.size());
		Point point = destination.points.get(0);
		Assertions.assertEquals("network.join", point.name());
		Assertions.assertEquals("proxy", point.properties().get("layer"));
		Assertions.assertEquals("lobby", point.properties().get("to_server"));
		Assertions.assertEquals(60_000L, point.properties().get("rejoin_grace_ms"));
		Assertions.assertEquals("example.com", point.properties().get("join_host"));
		Assertions.assertEquals("java", point.properties().get("platform"));
		Assertions.assertEquals("player", point.actor().kind());
		Assertions.assertEquals(join.playerUuid().toString(), point.actor().id());
		Assertions.assertEquals(1, destination.clientIps.size());
	}

	@Test
	void testEntryReporterSendsNoAddressWhenGeoIsDisabled() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID).replace("enabled: true", "enabled: false"));

		Assertions.assertTrue(harness.runtime.reportJoin(PluginHarness.proxyJoin(UUID.randomUUID(), null)));

		PluginHarness.FakeDestination destination = harness.destinations.get(0);
		Assertions.assertEquals(1, destination.points.size());
		Assertions.assertTrue(destination.clientIps.isEmpty());
	}

	@Test
	void testEntriesAreDroppedWhileRegistrationFails() {
		harness.failNextRegistrationsWith(ConnectionState.TEMPORARILY_UNAVAILABLE);
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		Assertions.assertFalse(harness.runtime.reportJoin(PluginHarness.proxyJoin(UUID.randomUUID(), null)));
		Assertions.assertTrue(harness.destinations.get(0).points.isEmpty());
	}

	@Test
	void testNoSecretsNameOrAddressAreLogged() {
		harness.rejectNextRegistrationsWith(ConnectionState.UNAUTHORIZED);
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		harness.destinations.get(0).responder = PluginHarness.FakeDestination::accepted;
		harness.scheduler.fire();
		harness.runtime.reportJoin(PluginHarness.proxyJoin(UUID.randomUUID(), CLIENT_ADDRESS));

		String loggedLines = String.join("\n", harness.log.all());
		String everything = loggedLines + harness.runtime.status() + harness.destinations.get(0).registrations;
		Assertions.assertFalse(harness.log.all().isEmpty());
		Assertions.assertFalse(loggedLines.contains(API_KEY));
		Assertions.assertFalse(loggedLines.contains(CLIENT_ADDRESS));
		Assertions.assertFalse(loggedLines.contains(PLAYER_NAME));
		Assertions.assertFalse(everything.contains(CLIENT_ADDRESS));
	}

	@Test
	void testDisabledModeStopsTimerClosesConnectionAndDropsEntries() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		harness.runtime.disable();

		Assertions.assertTrue(harness.scheduler.cancelled);
		Assertions.assertTrue(harness.destinations.get(0).closed);
		Assertions.assertFalse(harness.runtime.status().exportsEnabled());
		Assertions.assertFalse(harness.runtime.reportJoin(PluginHarness.proxyJoin(UUID.randomUUID(), null)));
	}

	@Test
	void testReloadRacesLeaveOneOpenConnectionForTheLastConfig() throws Exception {
		harness.start(PluginHarness.configText("Survival", SERVER_ID, "key-0"));
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			List<Future<?>> rounds = new ArrayList<>();
			for (int worker = 0; worker < 4; worker++) {
				int workerIndex = worker;
				rounds.add(pool.submit(() -> {
					for (int round = 0; round < 25; round++) {
						harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID, "key-" + ((workerIndex + round) % 3)));
						harness.runtime.reload();
						harness.runtime.reportJoin(PluginHarness.proxyJoin(UUID.randomUUID(), null));
					}
				}));
			}
			for (Future<?> round : rounds) {
				round.get();
			}
		} finally {
			pool.shutdownNow();
		}

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID, "key-final"));
		harness.runtime.reload();

		List<PluginHarness.FakeDestination> open = harness.open();
		Assertions.assertEquals(1, open.size());
		Assertions.assertEquals("key-final", open.get(0).config.apiKey());
		Assertions.assertTrue(harness.runtime.status().exportsEnabled());
	}

	@Test
	void testReloadAsyncRepliesWithTheStatusAfterTheSwap() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		harness.configFile.replaceText(PluginHarness.configText("Lobby", SERVER_ID));

		PluginStatus status = harness.runtime.reloadAsync().join();

		Assertions.assertEquals("Lobby", status.serverName());
		Assertions.assertTrue(status.exportsEnabled());
		Assertions.assertEquals(1, harness.destinations.size());
	}

	@Test
	void testAbandonedItemsOfAClosedConnectionAreAccounted() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		harness.last().abandonOnClose = 3;

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID, "rotated-key-value"));
		harness.runtime.reload();

		Assertions.assertEquals(3, harness.runtime.status().abandonedItems());
	}
}
