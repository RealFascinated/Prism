package cc.fascinated.prism.minecraft.paper.entry;

import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.minecraft.config.PaperConfig;
import cc.fascinated.prism.minecraft.entry.ProxyLinkMessage;
import cc.fascinated.prism.minecraft.lifecycle.PluginRuntime;
import cc.fascinated.prism.minecraft.platform.PluginScheduler;
import cc.fascinated.prism.minecraft.status.PluginFault;
import java.time.Duration;

/**
 * Listens for the proxy's {@code prism:link} message, which names the proxy and this server's backend name. Only a proxy
 * that forwards players with modern Velocity forwarding may link a server, so a client or an unverified backend cannot
 * attach itself to a proxy. When a forwarding proxy exists but never links within {@link #NOTICE_DELAY} of the first
 * join, admins are told to install the proxy plugin.
 */
public final class ProxyLink {

	/** The plugin message channel the proxy sends its link on. */
	public static final String CHANNEL = ProxyLinkMessage.CHANNEL;

	/** How long after the first player join a forwarding proxy may stay silent before admins are told. */
	public static final Duration NOTICE_DELAY = Duration.ofSeconds(10);

	private static final String VELOCITY_NOTICE = "This server is behind a proxy without the Prism Velocity plugin. Install it on the proxy to count network sessions exactly. Until then each server visit counts as a session.";
	private static final String BUNGEECORD_NOTICE = "This server is behind a proxy without the Prism BungeeCord plugin. Install it on the proxy to count network sessions exactly. Until then each server visit counts as a session.";

	private final PluginRuntime<PaperConfig> runtime;
	private final PluginScheduler scheduler;
	private final EntryOwnership entryOwnership;
	private boolean firstJoinSeen;
	private boolean noticeShown;
	private Runnable stopNoticeTimer;
	private ProxyLinkMessage link;
	private long ignoredMessages;

	/**
	 * Creates the listener. Link messages are only trusted once the entry decision says the proxy forwards players.
	 *
	 * @param runtime receives the proxy notice shown to admins
	 * @param scheduler runs the one-shot notice timer
	 * @param entryOwnership supplies the forwarding decision
	 */
	public ProxyLink(PluginRuntime<PaperConfig> runtime, PluginScheduler scheduler, EntryOwnership entryOwnership) {
		this.runtime = runtime;
		this.scheduler = scheduler;
		this.entryOwnership = entryOwnership;
	}

	/**
	 * Starts the notice timer on the first player join that comes once the entry decision exists, when a forwarding proxy
	 * is detected and no link has arrived yet. A join before the decision does not count as the first join, so the notice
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
		if (current.forwarding() == EntryOwnership.Forwarding.NONE || current.guidance() != null || link != null) {
			return;
		}
		stopNoticeTimer = scheduler.scheduleRepeating(NOTICE_DELAY, this::onNoticeDue);
	}

	/**
	 * Handles one {@code prism:link} message. A trusted, well-formed link is kept until registration sends it and clears
	 * any proxy notice. Anything else is ignored and counted.
	 *
	 * @param message the raw message body
	 */
	public synchronized void acceptMessage(byte[] message) {
		EntryOwnership.Decision current = entryOwnership.decision();
		ProxyLinkMessage parsed = ProxyLinkMessage.decode(message);
		if (parsed == null || current == null || !current.trustsLinks()) {
			ignoredMessages++;
			return;
		}
		boolean changed = !parsed.equals(link);
		link = parsed;
		if (stopNoticeTimer != null) {
			stopNoticeTimer.run();
			stopNoticeTimer = null;
		}
		if (noticeShown) {
			noticeShown = false;
			runtime.setSetupNotice(null);
		}
		if (changed) {
			runtime.setProxyLink(new ServerRegistration.Proxy(parsed.proxyServerId(), parsed.backendName()));
		}
	}

	/**
	 * Tells whether a trusted link has been received.
	 *
	 * @return true once a trusted link arrived
	 */
	public synchronized boolean linked() {
		return link != null;
	}

	/**
	 * Returns how many link messages were ignored because they were malformed or untrusted.
	 *
	 * @return the ignored count since start
	 */
	public synchronized long ignoredMessages() {
		return ignoredMessages;
	}

	private synchronized void onNoticeDue() {
		if (stopNoticeTimer == null) {
			return;
		}
		stopNoticeTimer.run();
		stopNoticeTimer = null;
		if (link != null) {
			return;
		}
		EntryOwnership.Decision current = entryOwnership.decision();
		if (current == null || current.forwarding() == EntryOwnership.Forwarding.NONE) {
			return;
		}
		noticeShown = true;
		runtime.setSetupNotice(new PluginFault(PluginFault.Kind.SETUP, null, noticeText(current.forwarding())));
	}

	private static String noticeText(EntryOwnership.Forwarding forwarding) {
		return forwarding == EntryOwnership.Forwarding.BUNGEECORD_LEGACY ? BUNGEECORD_NOTICE : VELOCITY_NOTICE;
	}
}
