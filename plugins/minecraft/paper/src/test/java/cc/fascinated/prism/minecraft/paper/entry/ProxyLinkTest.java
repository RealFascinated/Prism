package cc.fascinated.prism.minecraft.paper.entry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.paper.support.PaperTestSupport;
import cc.fascinated.prism.minecraft.support.MemoryConfigStore;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.status.PluginStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ProxyLinkTest {

	private static final String VELOCITY_ENABLED = "proxies:\n  velocity:\n    enabled: true\n";
	private static final String BUNGEE_ENABLED = "settings:\n  bungeecord: true\n";
	private static final String BACKEND_NAME = "survival";

	@TempDir
	Path serverRoot;

	@Test
	void trustedVelocityLinkIsRegisteredOnceAndDeduplicated() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);
		assertEquals(1, fixture.destination.registrations.size());

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, PaperTestSupport.API_KEY));

		assertEquals(2, fixture.destination.registrations.size());
		assertEquals(
			new ServerRegistration.Proxy(UUID.fromString(PaperTestSupport.PROXY_SERVER_ID), BACKEND_NAME),
			fixture.destination.registrations.getLast().proxy());
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, PaperTestSupport.API_KEY));
		assertEquals(2, fixture.destination.registrations.size());
	}

	@Test
	void aChangedTrustedLinkRegistersAgainWithTheNewProxy() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);
		String otherProxyId = "0195f0a4-0000-7000-8000-0000000000bb";

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, PaperTestSupport.API_KEY));
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(otherProxyId, "lobby", PaperTestSupport.API_KEY));

		assertEquals(3, fixture.destination.registrations.size());
		assertEquals(
			new ServerRegistration.Proxy(UUID.fromString(otherProxyId), "lobby"),
			fixture.destination.registrations.getLast().proxy());
	}

	@ParameterizedTest
	@CsvSource({
		"LEGACY, secret-key, true",
		"LEGACY, other-key, false",
		"MODERN, other-key, true",
		"DIRECT, secret-key, false"
	})
	void testForwardingDecidesWhetherTheSignatureMatters(String setup, String proxyKey, boolean links) throws IOException {
		Fixture fixture = new Fixture(setup.equals("MODERN") ? VELOCITY_ENABLED : null, setup.equals("LEGACY") ? BUNGEE_ENABLED : null);

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, proxyKey));

		assertEquals(links ? 2 : 1, fixture.destination.registrations.size());
	}

	@Test
	void regressionLegacyLinkClearsTheInstallNotice() throws IOException {
		Fixture fixture = new Fixture(null, BUNGEE_ENABLED);
		fixture.link.onPlayerJoin();
		fixture.scheduler.fire(0);
		assertEquals(1, fixture.runtime.status().faults().size());

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, PaperTestSupport.API_KEY));

		assertTrue(fixture.runtime.status().faults().isEmpty());
	}

	@Test
	void aWronglySignedLinkReportsTheKeyMismatchInsteadOfASilentProxy() throws IOException {
		Fixture silent = new Fixture(null, BUNGEE_ENABLED);
		silent.link.onPlayerJoin();
		silent.scheduler.fire(0);
		PluginFault silentNotice = onlyFault(silent.runtime.status());

		Fixture fixture = new Fixture(null, BUNGEE_ENABLED);
		fixture.link.onPlayerJoin();
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, "other-key"));
		fixture.scheduler.fire(0);

		assertNotEquals(silentNotice, onlyFault(fixture.runtime.status()));
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, PaperTestSupport.API_KEY));
		assertTrue(fixture.runtime.status().faults().isEmpty());
	}

	@Test
	void regressionOnlineAdminsHearOfAKeyMismatchOnce() throws IOException {
		Fixture fixture = new Fixture(null, BUNGEE_ENABLED);
		byte[] wronglySigned = PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, "other-key");

		fixture.link.acceptMessage(wronglySigned);
		fixture.link.acceptMessage(wronglySigned);

		assertEquals(1, fixture.adminNotices);
	}

	@Test
	void malformedLinksAreIgnored() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);

		fixture.link.acceptMessage(new byte[] {1, 2, 3});
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID.toUpperCase(), BACKEND_NAME, PaperTestSupport.API_KEY));
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, "", PaperTestSupport.API_KEY));

		assertEquals(1, fixture.destination.registrations.size());
	}

	@Test
	void silentVelocityProxyShowsTheInstallNoticeAfterTenSeconds() {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);

		fixture.link.onPlayerJoin();

		assertEquals(1, fixture.scheduler.repeating.size());
		fixture.scheduler.fire(0);
		PluginFault notice = onlyFault(fixture.runtime.status());
		assertEquals(PluginFault.Kind.SETUP, notice.kind());
		assertTrue(fixture.scheduler.repeating.get(0).cancelled);
	}

	@Test
	void trustedLinkBeforeTheNoticeDeadlineStopsTheTimer() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);
		fixture.link.onPlayerJoin();
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, PaperTestSupport.API_KEY));
		fixture.scheduler.fire(0);

		assertTrue(fixture.runtime.status().faults().isEmpty());
		assertTrue(fixture.scheduler.repeating.get(0).cancelled);
	}

	@Test
	void trustedLinkAfterTheNoticeShowsRemovesIt() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);
		fixture.link.onPlayerJoin();
		fixture.scheduler.fire(0);
		assertEquals(1, fixture.runtime.status().faults().size());

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME, PaperTestSupport.API_KEY));

		assertTrue(fixture.runtime.status().faults().isEmpty());
	}

	@Test
	void regressionJoinBeforeTheFirstDecisionDoesNotLoseTheProxyNotice() {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null, false);

		fixture.link.onPlayerJoin();
		assertTrue(fixture.scheduler.repeating.isEmpty());

		fixture.ownership.resolve();
		fixture.link.onPlayerJoin();
		assertEquals(1, fixture.scheduler.repeating.size());
	}

	@Test
	void directServerJoinsStartNoTimer() {
		Fixture fixture = new Fixture(null, null);

		fixture.link.onPlayerJoin();

		assertTrue(fixture.scheduler.repeating.isEmpty());
	}

	private static PluginFault onlyFault(PluginStatus status) {
		assertEquals(1, status.faults().size(), status.faults().toString());
		return status.faults().get(0);
	}

	/** Wires a link to a runtime, a fake scheduler and an ownership resolved from the given settings files. */
	private final class Fixture {

		final PaperTestSupport.FakeScheduler scheduler = new PaperTestSupport.FakeScheduler();
		final PluginRuntime<PaperConfig> runtime;
		final PluginHarness.FakeDestination destination;
		final EntryOwnership ownership;
		final ProxyLink link;
		int adminNotices;

		/**
		 * Writes whichever settings are given and resolves the ownership from them; an absent one is written as false, so
		 * the server reads as direct.
		 *
		 * @param paperGlobalText the content of config/paper-global.yml, or null for a direct default
		 * @param spigotText the content of spigot.yml, or null for a direct default
		 */
		Fixture(String paperGlobalText, String spigotText) {
			this(paperGlobalText, spigotText, true);
		}

		/**
		 * Writes whichever settings are given and optionally resolves the ownership, so a test can join before the first decision.
		 *
		 * @param paperGlobalText the content of config/paper-global.yml, or null for a direct default
		 * @param spigotText the content of spigot.yml, or null for a direct default
		 * @param resolveNow whether the ownership is resolved before the fixture is returned
		 */
		Fixture(String paperGlobalText, String spigotText, boolean resolveNow) {
			try {
				Files.createDirectories(serverRoot.resolve("config"));
				Files.writeString(serverRoot.resolve("config").resolve("paper-global.yml"),
					paperGlobalText == null ? "proxies:\n  velocity:\n    enabled: false\n" : paperGlobalText, StandardCharsets.UTF_8);
				Files.writeString(serverRoot.resolve("spigot.yml"),
					spigotText == null ? "settings:\n  bungeecord: false\n" : spigotText, StandardCharsets.UTF_8);
			} catch (IOException writeFailure) {
				throw new IllegalStateException(writeFailure);
			}
			MemoryConfigStore configStore = new MemoryConfigStore(PaperTestSupport.configText(true));
			PluginHarness.FakeDestination[] created = new PluginHarness.FakeDestination[1];
			this.runtime = PaperTestSupport.runtime(scheduler, new PluginHarness.RecordingLog(), configStore,
				(configuration) -> {
					PluginHarness.FakeDestination fake = new PluginHarness.FakeDestination(configuration, ConnectionState.OK,
						PluginHarness.FakeDestination::accepted);
					created[0] = fake;
					return fake;
				});
			runtime.reload();
			this.destination = created[0];
			this.ownership = new EntryOwnership(runtime, scheduler, serverRoot);
			if (resolveNow) {
				ownership.resolve();
			}
			this.link = new ProxyLink(runtime, scheduler, ownership, () -> adminNotices++);
		}
	}
}
