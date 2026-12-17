package cc.fascinated.prism.minecraft.paper.entry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.paper.support.PaperTestSupport;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.status.PluginStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProxyLinkTest {

	private static final String VELOCITY_ENABLED = "proxies:\n  velocity:\n    enabled: true\n";
	private static final String BUNGEE_ENABLED = "settings:\n  bungeecord: true\n";
	private static final String BACKEND_NAME = "survival";

	@TempDir
	Path serverRoot;

	@Test
	void trustedVelocityLinkIsKeptAndStopsTheNoticeTimer() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));

		assertTrue(fixture.link.linked());
		assertEquals(0, fixture.link.ignoredMessages());
		fixture.link.onPlayerJoin();
		assertTrue(fixture.scheduler.repeating.isEmpty());
	}

	@Test
	void linkFromLegacyBungeecordForwardingIsIgnoredAndCounted() throws IOException {
		Fixture fixture = new Fixture(null, BUNGEE_ENABLED);

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));

		assertFalse(fixture.link.linked());
		assertEquals(1, fixture.link.ignoredMessages());
	}

	@Test
	void linkOnDirectServerIsIgnoredAndCounted() throws IOException {
		Fixture fixture = new Fixture(null, null);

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
	void linkArrivingBeforeAnyJoinIsStillKept() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));
		fixture.link.onPlayerJoin();

		assertTrue(fixture.link.linked());
		assertTrue(fixture.runtime.status().faults().isEmpty());
	}

	@Test
	void silentVelocityProxyShowsTheInstallNoticeAfterTenSeconds() {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);

		fixture.link.onPlayerJoin();

		assertEquals(1, fixture.scheduler.repeating.size());
		assertEquals(ProxyLink.NOTICE_DELAY, fixture.scheduler.repeating.get(0).interval);
		fixture.scheduler.fire(0);
		PluginFault notice = onlyFault(fixture.runtime.status());
		assertEquals(PluginFault.Kind.SETUP, notice.kind());
		assertTrue(notice.detail().contains("Prism Velocity plugin"), notice.detail());
		assertTrue(fixture.scheduler.repeating.get(0).cancelled);
	}

	@Test
	void silentBungeecordProxyNamesTheBungeecordPlugin() {
		Fixture fixture = new Fixture(null, BUNGEE_ENABLED);

		fixture.link.onPlayerJoin();
		fixture.scheduler.fire(0);

		assertTrue(onlyFault(fixture.runtime.status()).detail().contains("Prism BungeeCord plugin"));
	}

	@Test
	void linkBeforeTheDeadlineCancelsTheNotice() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);
		fixture.link.onPlayerJoin();

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));
		fixture.scheduler.fire(0);

		assertTrue(fixture.runtime.status().faults().isEmpty());
		assertTrue(fixture.scheduler.repeating.get(0).cancelled);
	}

	@Test
	void trustedLinkClearsTheShownNotice() throws IOException {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);
		fixture.link.onPlayerJoin();
		fixture.scheduler.fire(0);
		assertEquals(1, fixture.runtime.status().faults().size());

		fixture.link.acceptMessage(PaperTestSupport.linkMessage(PaperTestSupport.PROXY_SERVER_ID, BACKEND_NAME));

		assertTrue(fixture.runtime.status().faults().isEmpty());
	}

	@Test
	void onlyTheFirstJoinStartsTheTimer() {
		Fixture fixture = new Fixture(VELOCITY_ENABLED, null);

		fixture.link.onPlayerJoin();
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
		final PluginRuntime runtime;
		final ProxyLink link;

		/**
		 * Writes whichever settings are given; an absent one is written as false, so the server reads as direct.
		 *
		 * @param paperGlobalText the content of config/paper-global.yml, or null for a direct default
		 * @param spigotText the content of spigot.yml, or null for a direct default
		 */
		Fixture(String paperGlobalText, String spigotText) {
			try {
				Files.createDirectories(serverRoot.resolve("config"));
				Files.writeString(serverRoot.resolve("config").resolve("paper-global.yml"),
					paperGlobalText == null ? "proxies:\n  velocity:\n    enabled: false\n" : paperGlobalText, StandardCharsets.UTF_8);
				Files.writeString(serverRoot.resolve("spigot.yml"),
					spigotText == null ? "settings:\n  bungeecord: false\n" : spigotText, StandardCharsets.UTF_8);
			} catch (IOException writeFailure) {
				throw new IllegalStateException(writeFailure);
			}
			PaperTestSupport.MemoryConfigFile configFile = new PaperTestSupport.MemoryConfigFile(PaperTestSupport.configText("auto", true));
			this.runtime = PaperTestSupport.runtime(scheduler, new PaperTestSupport.RecordingLog(), configFile);
			EntryOwnership ownership = new EntryOwnership(runtime, configFile, scheduler, serverRoot);
			ownership.resolve();
			this.link = new ProxyLink(runtime, scheduler, ownership);
		}
	}
}
