package cc.fascinated.prism.minecraft.lifecycle;

import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.status.PluginStatus;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
	void regressionRegistrationSendsTheSoftwareNameProvenBackendAccepts() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		Assertions.assertEquals("paper", harness.destinations.get(0).registrations.get(0).software());
	}

	@Test
	void regressionProxyLinkReachesRegistrationRightAwayAndOnReload() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		PluginHarness.FakeDestination destination = harness.destinations.get(0);
		Assertions.assertNull(destination.registrations.getLast().proxy());

		ServerRegistration.Proxy link = new ServerRegistration.Proxy(
			UUID.fromString("0195f0a4-0000-7000-8000-0000000000aa"), "survival");
		harness.runtime.setProxyLink(link);

		Assertions.assertEquals(2, destination.registrations.size());
		Assertions.assertEquals(link, destination.registrations.getLast().proxy());
		harness.runtime.setProxyLink(link);
		Assertions.assertEquals(2, destination.registrations.size());

		harness.runtime.reload();
		Assertions.assertEquals(link, destination.registrations.getLast().proxy());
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
	void regressionChangedCollectorSettingRebuildsTheConnection() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID) + "collectors:\n  online:\n    enabled: false\n");
		harness.runtime.reload();

		Assertions.assertEquals(2, harness.destinations.size());
		Assertions.assertTrue(harness.destinations.get(0).closed);
		Assertions.assertFalse(harness.last().config.collectors.online.enabled);
	}

	@Test
	void testChangedMobTypeCapRebuildsTheConnection() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID) + "collectors:\n  mobs:\n    max-types: 10\n");
		harness.runtime.reload();

		Assertions.assertEquals(2, harness.destinations.size());
		Assertions.assertTrue(harness.destinations.get(0).closed);
		Assertions.assertEquals(10, harness.last().config.collectors.mobs.maxTypes);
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

	@ParameterizedTest
	@ValueSource(strings = {"url", "key", "collectors"})
	void regressionReloadKeepsBackendPlayersWithoutQuitOrRejoin(String change) {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		UUID playerId = UUID.randomUUID();
		harness.runtime.backendLifecycle().join(playerId, PLAYER_NAME, Map.of(), Map.of());

		String text = PluginHarness.configText("Survival", SERVER_ID);
		harness.configFile.replaceText(switch (change) {
			case "url" -> text.replace("analytics.example.com", "other.example.com");
			case "key" -> PluginHarness.configText("Survival", SERVER_ID, "rotated-key-value");
			default -> text + "collectors:\n  online:\n    enabled: false\n";
		});
		harness.runtime.reload();

		Assertions.assertEquals(List.of("player.join"), names(harness.destinations.get(0)));
		Assertions.assertEquals(List.of(), names(harness.last()));
		Assertions.assertEquals(PLAYER_NAME, harness.last().traitPoints.getLast().properties().get("player_name"));
		Assertions.assertEquals(1, harness.runtime.trackedPlayers());
		Assertions.assertTrue(harness.runtime.backendLifecycle().quit(playerId, "disconnected"));
		Assertions.assertEquals(List.of("player.quit"), names(harness.last()));
	}

	@Test
	void regressionPlayerWhoQuitsWhileSettingsAreInvalidIsForgottenAndTheRestContinue() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		UUID staying = UUID.randomUUID();
		UUID leaving = UUID.randomUUID();
		harness.runtime.backendLifecycle().join(staying, PLAYER_NAME, Map.of(), Map.of());
		harness.runtime.backendLifecycle().join(leaving, PLAYER_NAME, Map.of(), Map.of());

		harness.configFile.replaceText("prism: {}\n");
		harness.runtime.reload();
		harness.runtime.backendLifecycle().quit(leaving, "disconnected");
		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID));
		harness.runtime.reload();

		Assertions.assertEquals(List.of("player.join", "player.join"), names(harness.destinations.get(0)));
		Assertions.assertEquals(1, harness.runtime.trackedPlayers());
		Assertions.assertTrue(harness.runtime.backendLifecycle().quit(staying, "disconnected"));
		Assertions.assertEquals(List.of("player.quit"), names(harness.last()));
	}

	@Test
	void regressionReloadKeepsProxyPlayersSwitchingAndQuitting() {
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		var join = PluginHarness.proxyJoin(UUID.randomUUID(), null);
		harness.runtime.reportProxyJoin(join);

		harness.configFile.replaceText(PluginHarness.configText("Survival", SERVER_ID, "rotated-key-value"));
		harness.runtime.reload();
		harness.runtime.reportProxySwitch(join.playerUuid(), join.connectionId(), join.playerName(), "lobby", "survival");
		harness.runtime.reportProxyQuit(join.playerUuid(), join.connectionId(), "disconnected");

		Assertions.assertEquals(List.of("network.join"), names(harness.destinations.get(0)));
		Assertions.assertEquals(List.of("network.switch", "network.quit"), names(harness.last()));
		Assertions.assertEquals("survival", harness.last().points.getLast().properties().get("from_server"));
		Assertions.assertEquals(PLAYER_NAME, harness.last().traitPoints.getLast().properties().get("player_name"));
	}

	private static List<String> names(PluginHarness.FakeDestination destination) {
		return destination.points.stream().map(Point::name).toList();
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
		Assertions.assertTrue(harness.configFile.readText().contains(SERVER_ID));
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
	void testDeletedServerIsNeverRegisteredAgainWithItsId() {
		harness.rejectNextRegistrationsWith(ConnectionState.SERVER_DELETED);
		harness.start(PluginHarness.configText("Survival", SERVER_ID));
		harness.scheduler.fire();
		harness.runtime.reload();

		Assertions.assertEquals(1, harness.destinations.get(0).registrations.size());
		Assertions.assertFalse(harness.runtime.status().exportsEnabled());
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
		Assertions.assertEquals(join.playerUuid().toString(), point.actor().id());
		Assertions.assertEquals(1, destination.clientIps.size());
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
		Assertions.assertEquals("key-final", open.get(0).config.prism.apiKey);
		Assertions.assertTrue(harness.runtime.status().exportsEnabled());
	}
}
