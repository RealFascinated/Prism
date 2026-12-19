package cc.fascinated.prism.minecraft.status;

import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.DeliveryCounts;
import cc.fascinated.prism.client.delivery.DeliveryError;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import cc.fascinated.prism.minecraft.message.Formatting;
import cc.fascinated.prism.minecraft.message.MessageColors;
import cc.fascinated.prism.minecraft.message.Messages;
import cc.fascinated.prism.minecraft.vote.VoteTally;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToLongFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;

/**
 * Turns a {@link PluginStatus} into the lines the status command shows. Every platform prints the same lines, so an
 * admin reads the same report wherever the plugin runs.
 */
public final class StatusRenderer {

	private static final String NEVER = "Never";

	/**
	 * Builds the status report using the current time for its relative timestamps.
	 *
	 * @param status the status to describe
	 * @return the header line followed by one indented line per fact, in the order an admin reads them
	 */
	public static List<Component> render(PluginStatus status) {
		return render(status, Instant.now());
	}

	/**
	 * Builds the status report using a supplied time for its relative timestamps.
	 *
	 * @param status the status to describe
	 * @param now the current time
	 * @return the header line followed by one indented line per fact, in the order an admin reads them
	 */
	public static List<Component> render(PluginStatus status, Instant now) {
		List<Component> lines = new ArrayList<>();
		lines.add(Messages.header("Status"));
		lines.add(line("Version", versionValue(status)));
		lines.add(line("Software", Component.text(status.software(), MessageColors.VALUE)));
		lines.add(line("Server", serverValue(status)));
		lines.add(line("State", stateValue(status)));
		lines.add(line("Last success", successValue(status.health(), now)));
		lines.add(line("Last error", errorValue(status.health(), status.lastFault(), now)));
		lines.add(line("Registration", registrationValue(status.lastRegisteredAt(), now)));
		if (status.readyUpdateVersion() != null) {
			lines.add(line("Update", Component.text("ready v" + status.readyUpdateVersion(), MessageColors.SUCCESS)));
		}
		if (status.delivery() != null) {
			DeliveryStats delivery = status.delivery();
			lines.add(line("Events", deliveryValue(DeliveryCounts::events, delivery)));
			lines.add(line("Metrics", deliveryValue(DeliveryCounts::metrics, delivery)));
		}
		if (status.abandonedItems() > 0) {
			lines.add(line("Abandoned on reload", Component.text(Formatting.number(status.abandonedItems()), MessageColors.ERROR)));
		}
		PluginActivity activity = status.activity();
		lines.add(line("Players tracked", Component.text(Formatting.number(activity.trackedPlayers()), MessageColors.VALUE)));
		for (Map.Entry<String, String> reading : activity.collectorReadings().entrySet()) {
			lines.add(line("Collector " + reading.getKey(), Component.text(reading.getValue(), MessageColors.VALUE)));
		}
		if (activity.votes() != null) {
			lines.add(line("Votes", votesValue(activity.votes())));
		}
		for (PluginFault fault : status.faults()) {
			lines.add(Messages.problem(fault.detail() + (fault.setting() == null ? "" : " (" + fault.setting() + ")")));
		}
		return List.copyOf(lines);
	}

	private static Component line(String label, Component value) {
		return Component.text("  ").append(Messages.keyValue(label, value));
	}

	private static Component versionValue(PluginStatus status) {
		String api = status.delivery() == null ? "API unavailable" : "API " + status.delivery().apiVersion();
		return Component.text(status.pluginVersion(), MessageColors.VALUE)
			.append(Component.text(" · ", MessageColors.SEPARATOR))
			.append(Component.text(api, status.delivery() == null ? MessageColors.ERROR : MessageColors.VALUE));
	}

	private static Component serverValue(PluginStatus status) {
		return status.serverName() == null
			? Component.text("not usable, see problems", MessageColors.ERROR)
			: Component.text(status.serverName(), MessageColors.VALUE);
	}

	private static Component stateValue(PluginStatus status) {
		if (!status.exportsEnabled()) {
			return Component.text("Not exporting", MessageColors.ERROR);
		}
		boolean provenHealthy = status.health() != null && status.health().lastSuccessAt() != null;
		return provenHealthy
			? Component.text("Exporting", MessageColors.SUCCESS)
			: Component.text("Waiting for first send", MessageColors.WARNING);
	}

	private static Component successValue(ConnectionHealth health, Instant now) {
		Instant lastSuccessAt = health == null ? null : health.lastSuccessAt();
		return lastSuccessAt == null
			? Component.text(NEVER, MessageColors.VALUE)
			: timestamped(lastSuccessAt, now, MessageColors.VALUE);
	}

	private static Component errorValue(ConnectionHealth health, PluginFault lastFault, Instant now) {
		DeliveryError lastError = health == null ? null : health.lastError();
		if (lastError != null) {
			String detail = lastError.message() == null || lastError.message().isBlank()
				? lastError.reason().name().toLowerCase(Locale.ROOT).replace('_', ' ')
				: lastError.message().trim();
			return Component.text()
				.append(timestamped(lastError.occurredAt(), now, MessageColors.ERROR))
				.append(Component.text(" · " + detail, MessageColors.ERROR))
				.build();
		}
		return lastFault == null
			? Component.text(NEVER, MessageColors.VALUE)
			: Component.text(lastFault.detail(), MessageColors.ERROR);
	}

	private static Component registrationValue(Instant registeredAt, Instant now) {
		if (registeredAt == null) {
			return Component.text("Not registered yet", MessageColors.WARNING);
		}
		return Component.text()
			.append(Component.text("Registered ", MessageColors.SUCCESS))
			.append(timestamped(registeredAt, now, MessageColors.SUCCESS))
			.build();
	}

	private static Component timestamped(Instant at, Instant now, TextColor color) {
		return Component.text(Formatting.relativeTime(at, now), color)
			.hoverEvent(HoverEvent.showText(Component.text(Formatting.timestamp(at), MessageColors.TEXT)));
	}

	private static Component deliveryValue(ToLongFunction<DeliveryCounts> pick, DeliveryStats delivery) {
		long dropped = pick.applyAsLong(delivery.dropped());
		return Component.text()
			.append(Component.text("sent " + Formatting.number(pick.applyAsLong(delivery.sent())), MessageColors.VALUE))
			.append(Component.text(" · ", MessageColors.SEPARATOR))
			.append(Component.text("queued " + Formatting.number(pick.applyAsLong(delivery.queued())), MessageColors.VALUE))
			.append(Component.text(" · ", MessageColors.SEPARATOR))
			.append(Component.text("in flight " + Formatting.number(pick.applyAsLong(delivery.inFlight())), MessageColors.VALUE))
			.append(Component.text(" · ", MessageColors.SEPARATOR))
			.append(Component.text("dropped " + Formatting.number(dropped), dropped > 0 ? MessageColors.ERROR : MessageColors.VALUE))
			.build();
	}

	private static Component votesValue(VoteTally votes) {
		if (!votes.sourceInstalled()) {
			return Component.text("idle, no vote plugin detected", MessageColors.VALUE);
		}
		long skipped = votes.skippedUnknownPlayer() + votes.skippedInvalidSite();
		return Component.text()
			.append(Component.text("received " + Formatting.number(votes.received()), MessageColors.VALUE))
			.append(Component.text(" · ", MessageColors.SEPARATOR))
			.append(Component.text("recorded " + Formatting.number(votes.recorded()), MessageColors.VALUE))
			.append(Component.text(" · ", MessageColors.SEPARATOR))
			.append(Component.text("skipped " + Formatting.number(skipped), skipped > 0 ? MessageColors.WARNING : MessageColors.VALUE))
			.append(Component.text(" (unknown player " + Formatting.number(votes.skippedUnknownPlayer())
				+ ", invalid site " + Formatting.number(votes.skippedInvalidSite()) + ")", MessageColors.TEXT))
			.build();
	}
}
