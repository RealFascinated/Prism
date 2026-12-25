package cc.fascinated.prism.minecraft.notice;

import cc.fascinated.prism.minecraft.message.Messages;
import cc.fascinated.prism.minecraft.platform.PluginLog;
import cc.fascinated.prism.minecraft.status.PluginFault;
import cc.fascinated.prism.minecraft.status.PluginStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * Tells admins about the one fault that matters most right now. The console hears about a fault when it appears, then
 * at most once every five minutes while it stays unchanged, and hears that delivery recovered. Admins see the current
 * fault when they join. Past faults never repeat here; the status command shows them.
 */
public final class AdminNotifier {

	/** How long an unchanged fault stays quiet on the console before it is repeated. */
	static final Duration REPEAT_INTERVAL = Duration.ofMinutes(5);

	private final PluginLog log;
	private final Clock clock;
	private final String commandName;
	private PluginFault warnedFault;
	private Instant warnedAt;
	private String announcedUpdate;

	/**
	 * Creates the notifier.
	 *
	 * @param log the server console
	 * @param clock the time source for the repeat interval
	 * @param commandName the admin command's root word without the slash, named in the reload hint
	 */
	public AdminNotifier(PluginLog log, Clock clock, String commandName) {
		this.log = log;
		this.clock = clock;
		this.commandName = commandName;
	}

	/**
	 * Returns the fault that matters most right now: the first one in the status, which lists setup problems before
	 * registration problems.
	 *
	 * @param status the current status
	 * @return the fault to act on, or null when nothing needs attention
	 */
	static PluginFault currentFault(PluginStatus status) {
		return status.faults().isEmpty() ? null : status.faults().get(0);
	}

	/**
	 * Writes the console line for a status change, a repeat or a recovery.
	 *
	 * @param status the status after the change
	 */
	public synchronized void observe(PluginStatus status) {
		String readyUpdate = status.readyUpdateVersion();
		if (readyUpdate != null && !readyUpdate.equals(announcedUpdate)) {
			log.info(updateNotice(readyUpdate));
			announcedUpdate = readyUpdate;
		}
		PluginFault current = currentFault(status);
		if (current == null) {
			if (warnedFault != null) {
				log.info("Prism delivery is working again.");
			}
			warnedFault = null;
			warnedAt = null;
			return;
		}
		Instant now = clock.instant();
		boolean changed = !current.equals(warnedFault);
		boolean repeatDue = warnedAt != null && !now.isBefore(warnedAt.plus(REPEAT_INTERVAL));
		if (changed || repeatDue) {
			log.warn(PlainTextComponentSerializer.plainText().serialize(notice(current)));
			warnedFault = current;
			warnedAt = now;
		}
	}

	/**
	 * Returns the line an admin sees on joining: the fault that needs action, otherwise a downloaded update waiting for
	 * a restart, otherwise nothing.
	 *
	 * @param status the current status
	 * @return the notice, empty when there is nothing to act on
	 */
	public Optional<Component> joinMessage(PluginStatus status) {
		PluginFault current = currentFault(status);
		if (current != null) {
			return Optional.of(notice(current));
		}
		String readyUpdate = status.readyUpdateVersion();
		return readyUpdate == null ? Optional.empty() : Optional.of(Messages.info(updateNotice(readyUpdate)));
	}

	/**
	 * Says that a new version is on disk and applies on the next restart.
	 *
	 * @param version the downloaded version
	 * @return one sentence for the console and the admin
	 */
	static String updateNotice(String version) {
		return "Prism " + version + " was downloaded. Restart the server to apply it.";
	}

	private Component notice(PluginFault fault) {
		return Messages.error(actionMessage(fault));
	}

	/**
	 * Says what the admin should do about a fault. Names the setting when one is involved, and says when no action is
	 * needed.
	 *
	 * @param fault the fault to explain
	 * @return one sentence for the admin, without secrets
	 */
	String actionMessage(PluginFault fault) {
		String reload = "then run /" + commandName + " reload.";
		return switch (fault.kind()) {
			case MISSING_SETTING, INVALID_SETTING, INVALID_SERVER_ID -> fault.setting() == null
				? fault.detail() + " Fix config.yml, " + reload
				: "Fix " + fault.setting() + " in config.yml, " + reload;
			case PERSISTENCE_FAILED -> fault.detail() + " Fix it, " + reload;
			case UNAUTHORIZED -> "Prism refused the secret key. Check prism.api-key in config.yml, " + reload;
			case INVALID_URL -> "prism.url does not lead to a Prism API. Check it, " + reload;
			case UNREACHABLE -> "Prism could not be reached. Check prism.url and the connection, " + reload;
			case PROJECT_ARCHIVED -> "The Prism project is archived and accepts no data. Restore it in Prism to resume exports.";
			case TEMPORARILY_UNAVAILABLE -> "Prism is busy or failing. Exports resume on their own, no action is needed.";
			case SETUP, SERVER_DELETED, REJECTED -> fault.detail();
		};
	}
}
