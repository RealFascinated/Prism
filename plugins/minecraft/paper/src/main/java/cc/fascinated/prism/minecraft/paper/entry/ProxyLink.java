package cc.fascinated.prism.minecraft.paper.entry;

import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import cc.fascinated.prism.minecraft.status.PluginFault;
import java.time.Duration;

/**
 * Listens for the proxy's {@code prism:link} message, which names the proxy and this server's backend name. Modern
 * Velocity forwarding authenticates the proxy by itself. Legacy forwarding does not, so there the message must be signed
 * with this server's API key, or a client could attach the server to a proxy of its choosing. Admins are told, at once
 * when online and on joining otherwise, when the
 * signature does not match, or when a forwarding proxy never links within {@link #NOTICE_DELAY} of the first join.
 */
public final class ProxyLink {

	/** How long after the first player join a forwarding proxy may stay silent before admins are told. */
	public static final Duration NOTICE_DELAY = Duration.ofSeconds(10);

	private static final String VELOCITY_NOTICE = "This server is behind a proxy without the Prism Velocity plugin. Install it on the proxy to count network sessions exactly. Until then each server visit counts as a session.";
	private static final String LEGACY_NOTICE = "This server has no link from its proxy. Install or update the Prism plugin on BungeeCord or Velocity to count network sessions exactly. Until then each server visit counts as a session.";
	private static final String KEY_MISMATCH_NOTICE = "The proxy uses a different Prism API key. Set the same key on the proxy and this server.";

	private final PluginRuntime<PaperConfig> runtime;
	private final PluginScheduler scheduler;
	private final EntryOwnership entryOwnership;
	private boolean firstJoinSeen;
	private final Runnable tellOnlineAdmins;
	private String shownNotice;
	private boolean keyMismatch;
	private Runnable stopNoticeTimer;
	private ProxyLinkMessage link;

	/**
	 * Creates the listener. Link messages are only accepted once the entry decision says the proxy forwards players.
	 *
	 * @param runtime receives the proxy notice shown to admins and supplies the API key that signatures are checked against
	 * @param scheduler runs the one-shot notice timer
	 * @param entryOwnership supplies the forwarding decision
	 * @param tellOnlineAdmins shows the current notice to the admins already online
	 */
	public ProxyLink(PluginRuntime<PaperConfig> runtime, PluginScheduler scheduler, EntryOwnership entryOwnership,
		Runnable tellOnlineAdmins) {
		this.runtime = runtime;
		this.scheduler = scheduler;
		this.entryOwnership = entryOwnership;
		this.tellOnlineAdmins = tellOnlineAdmins;
	}

	/**
	 * Starts the notice timer on the first player join that comes once the entry decision exists, when a forwarding proxy
	 * is detected and no link, valid or wrongly signed, has arrived yet. A join before the decision does not count as the first join, so the notice
	 * is never lost to that race. Later joins do not start it again.
	 */
	public synchronized void onPlayerJoin() {
		if (firstJoinSeen) {
			return;
		}
		EntryOwnership.Decision current = entryOwnership.decision();
		if (current == null) {
			return;
		}
		firstJoinSeen = true;
		if (current.forwarding() == EntryOwnership.Forwarding.NONE || current.guidance() != null || link != null || keyMismatch) {
			return;
		}
		stopNoticeTimer = scheduler.scheduleRepeating(NOTICE_DELAY, this::onNoticeDue);
	}

	/**
	 * Handles one {@code prism:link} message. A trusted, well-formed link is kept until registration sends it and clears
	 * any proxy notice. A wrongly signed link on legacy forwarding tells admins the keys differ. Anything else is ignored.
	 *
	 * @param message the raw message body
	 */
	public synchronized void acceptMessage(byte[] message) {
		EntryOwnership.Decision current = entryOwnership.decision();
		ProxyLinkMessage parsed = ProxyLinkMessage.decode(message);
		PaperConfig config = runtime.config();
		if (parsed == null || current == null || current.forwarding() == EntryOwnership.Forwarding.NONE) {
			return;
		}
		if (!current.authenticatesProxy()) {
			if (config == null) {
				return;
			}
			if (!parsed.signedWith(config.prism().apiKey)) {
				keyMismatch = true;
				stopNoticeTimer();
				showNotice(KEY_MISMATCH_NOTICE);
				return;
			}
		}
		boolean changed = !parsed.equals(link);
		link = parsed;
		keyMismatch = false;
		stopNoticeTimer();
		if (shownNotice != null) {
			shownNotice = null;
			runtime.setSetupNotice(null);
		}
		if (changed) {
			runtime.setProxyLink(new ServerRegistration.Proxy(parsed.proxyServerId(), parsed.backendName()));
		}
	}

	private synchronized void onNoticeDue() {
		if (stopNoticeTimer == null) {
			return;
		}
		stopNoticeTimer();
		if (link != null) {
			return;
		}
		EntryOwnership.Decision current = entryOwnership.decision();
		if (current == null || current.forwarding() == EntryOwnership.Forwarding.NONE) {
			return;
		}
		showNotice(noticeText(current.forwarding()));
	}

	private void stopNoticeTimer() {
		if (stopNoticeTimer != null) {
			stopNoticeTimer.run();
			stopNoticeTimer = null;
		}
	}

	private void showNotice(String text) {
		runtime.setSetupNotice(new PluginFault(PluginFault.Kind.SETUP, null, text));
		if (!text.equals(shownNotice)) {
			shownNotice = text;
			tellOnlineAdmins.run();
		}
	}

	private static String noticeText(EntryOwnership.Forwarding forwarding) {
		return forwarding == EntryOwnership.Forwarding.BUNGEECORD_LEGACY ? LEGACY_NOTICE : VELOCITY_NOTICE;
	}
}
