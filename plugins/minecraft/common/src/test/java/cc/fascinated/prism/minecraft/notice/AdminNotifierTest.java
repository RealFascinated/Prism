package cc.fascinated.prism.minecraft.notice;

import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.status.PluginStatus;
import cc.fascinated.prism.minecraft.support.PluginHarness;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

final class AdminNotifierTest {

	private static final PluginFault UNREACHABLE = new PluginFault(PluginFault.Kind.UNREACHABLE, "prism.url", "Prism could not be reached.");
	private static final PluginFault UNAUTHORIZED = new PluginFault(PluginFault.Kind.UNAUTHORIZED, "prism.api-key", "Prism refused the secret key.");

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
	}

	@Test
	void testRecoveryClearsTheNoticeAndANewFaultWarnsAgain() {
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();
		AdminNotifier notifier = new AdminNotifier(log, new PluginHarness.MutableClock(Instant.EPOCH), "prism");
		PluginStatus recovered = new PluginStatus(true, List.of(), Instant.EPOCH, UNREACHABLE, "Survival", "Paper", "0.1.0", null, null, null, 0, PluginActivity.NONE);

		notifier.observe(status(UNREACHABLE));
		notifier.observe(status());

		Assertions.assertEquals(List.of("Prism delivery is working again."), log.infos);
		Assertions.assertTrue(notifier.joinMessage(recovered).isEmpty());
		notifier.observe(recovered);
		Assertions.assertEquals(1, log.warnings.size());

		notifier.observe(status(UNREACHABLE));
		Assertions.assertEquals(2, log.warnings.size());
	}

	@Test
	void testAdminJoinSeesTheSingleMostImportantFault() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID, ""));
		harness.runtime.setSetupNotice(new PluginFault(PluginFault.Kind.SETUP, null, "Add the Prism proxy reporter."));
		PluginHarness.RecordingSender admin = PluginHarness.RecordingSender.admin();

		harness.runtime.notifyAdminJoin(true, admin::reply);

		Assertions.assertEquals(1, admin.replies.size());
		Assertions.assertTrue(admin.replies.get(0).contains("prism.api-key"));
	}

	@Test
	void regressionFaultWithoutSettingNeverPrintsNull() {
		PluginHarness.RecordingLog log = new PluginHarness.RecordingLog();
		AdminNotifier notifier = new AdminNotifier(log, new PluginHarness.MutableClock(Instant.EPOCH), "prism");

		notifier.observe(status(new PluginFault(PluginFault.Kind.INVALID_SETTING, null, "The config file is not valid: the YAML syntax is broken.")));

		Assertions.assertEquals(1, log.warnings.size());
		Assertions.assertFalse(log.warnings.getFirst().contains("null"), log.warnings.getFirst());
		Assertions.assertTrue(log.warnings.getFirst().contains("config.yml"), log.warnings.getFirst());
	}

	@Test
	void testPlayersNeverReceiveAdminNotices() {
		harness.start(PluginHarness.configText("Survival", PluginHarness.SERVER_ID, ""));
		PluginHarness.RecordingSender player = PluginHarness.RecordingSender.player();

		harness.runtime.notifyAdminJoin(false, player::reply);

		Assertions.assertTrue(player.replies.isEmpty());
	}

	private static PluginStatus status(PluginFault... faults) {
		return new PluginStatus(faults.length == 0, List.of(faults), null, null, "Survival", "Paper", "0.1.0", null, null, null, 0, PluginActivity.NONE);
	}
}
