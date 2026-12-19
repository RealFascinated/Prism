package cc.fascinated.prism.minecraft.paper.entry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import org.junit.jupiter.params.provider.ValueSource;

class ProxyLinkTest {

	private static final String VELOCITY_ENABLED = "proxies:\n  velocity:\n    enabled: true\n";
	private static final String BUNGEE_ENABLED = "settings:\n  bungeecord: true\n";
	private static final String BACKEND_NAME = "survival";

	@TempDir
	Path serverRoot;

	@Test
	void trustedVelocityLinkIsKeptAndStopsTheNoticeTimer() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);
		assertEquals(1, fixture.destination.registrations.size());
		assertEquals(null, fixture.destination.registrations.getLast().proxy());

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));

		assertTrue(fixture.link.linked());
		assertEquals(0, fixture.link.ignoredMessages());
		assertEquals(2, fixture.destination.registrations.size());
		assertEquals(
			new ServerRegistration.Proxy(UUID.fromString(PaperTestSupport.PROXY_SERVER_ID), BACKEND_NAME),
			fixture.destination.registrations.getLast().proxy());
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));
		assertEquals(2, fixture.destination.registrations.size());
		fixture.link.onPlayerJoin();
		assertTrue(fixture.scheduler.repeating.isEmpty());
	}

	@Test
	void aChangedTrustedLinkRegistersAgainWithTheNewProxy() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);
		String otherProxyId = "0195f0a4-0000-7000-8000-0000000000bb";

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(otherProxyId, "lobby"));

		assertEquals(3, fixture.destination.registrations.size());
		assertEquals(
			new ServerRegistration.Proxy(UUID.fromString(otherProxyId), "lobby"),
			fixture.destination.registrations.getLast().proxy());
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	void testLinkFromAnUntrustedSetupIsIgnoredAndCounted(boolean legacyBungeecord) throws IOException {
		Fixture fixture = new Fixture(null, legacyBungeecord ? BUNGEE_ENABLED : null);

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));

		assertFalse(fixture.link.linked());
		assertEquals(1, fixture.link.ignoredMessages());
	}

	@Test
	void malformedLinksAreIgnoredAndCounted() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);

		fixture.link.acceptMessage(new byte[] {1, 2, 3});
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID.toUpperCase(), BACKEND_NAME));
		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, ""));

		assertFalse(fixture.link.linked());
		assertEquals(3, fixture.link.ignoredMessages());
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
	void testTrustedLinkRemovesTheNoticeWhetherItArrivesBeforeOrAfterItShows() throws IOException {
		Fixture linkedBeforeDeadline = new Fixture(VELOCITY_ENABLED, null);
		linkedBeforeDeadline.link.onPlayerJoin();
		linkedBeforeDeadline.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));
		linkedBeforeDeadline.scheduler.fire(0);

		assertTrue(linkedBeforeDeadline.runtime.status().faults().isEmpty());
		assertTrue(linkedBeforeDeadline.scheduler.repeating.get(0).cancelled);

		Fixture linkedAfterDeadline = new Fixture(VELOCITY_ENABLED, null);
		linkedAfterDeadline.link.onPlayerJoin();
		linkedAfterDeadline.scheduler.fire(0);
		assertEquals(1, linkedAfterDeadline.runtime.status().faults().size());

		linkedAfterDeadline.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));

		assertTrue(linkedAfterDeadline.runtime.status().faults().isEmpty());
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
			this.runtime = PaperTestSupport.runtime(scheduler, new PaperTestSupport.RecordingLog(), configStore,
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
			this.link = new ProxyLink(runtime, scheduler, ownership);
		}
	}
}
