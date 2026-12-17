package cc.fascinated.prism.minecraft.notice;

import cc.fascinated.prism.client.delivery.ConnectionState;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.status.PluginStatus;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class AdminNotifierTest {

	private static final PluginFault UNREACHABLE = new PluginFault(PluginFault.Kind.UNREACHABLE, "prism.url", "Prism could not be reached.");
	private static final PluginFault UNAUTHORIZED = new PluginFault(PluginFault.Kind.UNAUTHORIZED, "prism.api-key", "Prism refused the secret key.");
	private static final PluginFault MISSING_KEY = new PluginFault(PluginFault.Kind.MISSING_SETTING, "prism.api-key", "Enter the secret key for this project.");

	private PluginHarness harness;

	@BeforeEach
	void setUp() {
		harness = new PluginHarness();
	}

	@Test
	void testConsoleWarnsOnTransitionAndRepeatsAnUnchangedFaultEveryFiveMinutes() {
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();
		PluginHarness.MutableClock clock = new PluginHarness.MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
		AdminNotifier notifier = new AdminNotifier(log, clock, "prism");

		notifier.observe(status(UNREACHABLE));
		clock.advance(Duration.ofMinutes(1));
		notifier.observe(status(UNREACHABLE));
		Assertions.assertEquals(1, log.warnings.size());

		clock.advance(Duration.ofMinutes(4));
		notifier.observe(status(UNREACHABLE));
		Assertions.assertEquals(2, log.warnings.size());

		notifier.observe(status(UNAUTHORIZED));
		Assertions.assertEquals(3, log.warnings.size());
		Assertions.assertTrue(log.warnings.get(2).contains("prism.api-key"));
	}

	@Test
	void testRecoveryClearsTheNoticeAndANewFaultWarnsAgain() {
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();
		AdminNotifier notifier = new AdminNotifier(log, new PluginHarness.MutableClock(Instant.EPOCH), "prism");

		notifier.observe(status(UNREACHABLE));
		notifier.observe(status());

		Assertions.assertEquals(List.of("Prism delivery is working again."), log.infos);
		notifier.observe(status(UNREACHABLE));
		Assertions.assertEquals(2, log.warnings.size());
	}

	@Test
	void testReloadHintNamesTheProxyCommandOnVelocity() {
		AdminNotifier notifier = new AdminNotifier(new PluginHarness.RecordingLog(), new PluginHarness.MutableClock(Instant.EPOCH), "prismv");

		Component notice = notifier.joinMessage(status(MISSING_KEY)).orElseThrow();

		Assertions.assertEquals("Prism: Fix prism.api-key in config.yml, then run /prismv reload.", PlainTextComponentSerializer.plainText().serialize(notice));
	}

	@Test
	void testAdminJoinSeesTheSingleMostImportantFault() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID, ""));
		harness.runtime.setSetupNotice(new PluginFault(PluginFault.Kind.SETUP, null, "Add the Prism proxy reporter."));
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		harness.runtime.notifyAdminJoin(true, admin::reply);

		Assertions.assertEquals(1, admin.replies.size());
		Assertions.assertEquals("Prism: Fix prism.api-key in config.yml, then run /prism reload.", admin.replies.get(0));
	}

	@Test
	void testPlayersNeverReceiveAdminNotices() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID, ""));
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();

		harness.runtime.notifyAdminJoin(false, player::reply);

		Assertions.assertTrue(player.replies.isEmpty());
	}

	@Test
	void testHealthyAdminJoinGetsNothing() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		harness.runtime.notifyAdminJoin(true, admin::reply);

		Assertions.assertTrue(admin.replies.isEmpty());
	}

	@Test
	void testSetupNoticeReachesAdminsThroughTheSamePath() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		harness.runtime.setSetupNotice(new PluginFault(PluginFault.Kind.SETUP, null, "Add the Prism proxy reporter."));
		harness.runtime.notifyAdminJoin(true, admin::reply);

		Assertions.assertEquals(List.of("Prism: Add the Prism proxy reporter."), admin.replies);
		Assertions.assertTrue(harness.log.warnings.contains("Prism: Add the Prism proxy reporter."));
	}

	@Test
	void testHistoricalFaultAfterRecoveryIsNotAnnouncedAgain() {
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();
		AdminNotifier notifier = new AdminNotifier(log, new PluginHarness.MutableClock(Instant.EPOCH), "prism");
		PluginStatus recovered = new PluginStatus(true, List.of(), Instant.EPOCH, UNREACHABLE, "Survival", "Paper", "0.1.0", null, null, 0, PluginActivity.NONE);

		Assertions.assertTrue(notifier.joinMessage(recovered).isEmpty());
		notifier.observe(recovered);
		Assertions.assertTrue(log.warnings.isEmpty());
	}

	@Test
	void testRejectedRegistrationIsAnnouncedToAdmins() {
		harness.rejectNextRegistrationsWith(ConnectionState.OK);
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID));
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		harness.runtime.notifyAdminJoin(true, admin::reply);

		Assertions.assertEquals(1, admin.replies.size());
		Assertions.assertTrue(admin.replies.get(0).startsWith("Prism: Prism refused this server registration."));
	}

	private static PluginStatus status(PluginFault... faults) {
		return new PluginStatus(faults.length == 0, List.of(faults), null, null, "Survival", "Paper", "0.1.0", null, null, 0, PluginActivity.NONE);
	}
}
