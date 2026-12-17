package cc.fascinated.prism.minecraft.status;

import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.DeliveryCounts;
import cc.fascinated.prism.client.delivery.DeliveryError;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.minecraft.lifecycle.PluginActivity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * Turns a {@link PluginStatus} into the lines {@code /prism status} shows. Every platform prints the same lines, so an
 * admin reads the same report wherever the plugin runs.
 */
public final class StatusRenderer {

	private static final String WAITING_FOR_FIRST_SEND = "Waiting for first send";
	private static final String NEVER = "Never";

	/**
	 * Builds the status report.
	 *
	 * @param status the status to describe
	 * @return one line per fact, in the order an admin reads them
	 */
	public static List<String> render(PluginStatus status) {
		List<String> lines = new ArrayList<>();
		lines.add("Prism " + status.pluginVersion() + " on " + status.software() + ", " + apiLabel(status.delivery()));
		lines.add("Server: " + serverLabel(status));
		lines.add("State: " + stateLabel(status));
		lines.add("Last success: " + successLabel(status.health()));
		lines.add("Last error: " + errorLabel(status.health(), status.lastFault()));
		lines.add("Registration: " + registrationLabel(status.lastRegisteredAt()));
		if (status.delivery() != null) {
			DeliveryStats delivery = status.delivery();
			lines.add(countLine("Events", DeliveryCounts::events, delivery));
			lines.add(countLine("Metrics", DeliveryCounts::metrics, delivery));
		}
		if (status.abandonedItems() > 0) {
			lines.add("Abandoned on reload: " + status.abandonedItems());
		}
		PluginActivity activity = status.activity();
		lines.add("Players tracked: " + activity.trackedPlayers());
		for (Map.Entry<String, String> reading : activity.collectorReadings().entrySet()) {
			lines.add("Collector " + reading.getKey() + ": " + reading.getValue());
		}
		for (PluginFault fault : status.faults()) {
			lines.add("Problem: " + fault.detail() + (fault.setting() == null ? "" : " (" + fault.setting() + ")"));
		}
		return List.copyOf(lines);
	}

	private static String apiLabel(DeliveryStats delivery) {
		return delivery == null ? "API unavailable" : "API " + delivery.apiVersion();
	}

	private static String serverLabel(PluginStatus status) {
		return status.serverName() == null ? "not usable, see problems" : status.serverName();
	}

	private static String stateLabel(PluginStatus status) {
		if (!status.exportsEnabled()) {
			return "Not exporting";
		}
		boolean provenHealthy = status.health() != null && status.health().lastSuccessAt() != null;
		return provenHealthy ? "Healthy" : WAITING_FOR_FIRST_SEND;
	}

	private static String successLabel(ConnectionHealth health) {
		Instant lastSuccessAt = health == null ? null : health.lastSuccessAt();
		return lastSuccessAt == null ? NEVER : lastSuccessAt.toString();
	}

	private static String errorLabel(ConnectionHealth health, PluginFault lastFault) {
		DeliveryError lastError = health == null ? null : health.lastError();
		if (lastError != null) {
			return lastError.occurredAt() + ", " + lastError.reason().name().toLowerCase(Locale.ROOT).replace('_', ' ');
		}
		return lastFault == null ? NEVER : lastFault.detail();
	}

	private static String registrationLabel(Instant registeredAt) {
		return registeredAt == null ? "Not registered yet" : "Registered at " + registeredAt;
	}

	private static String countLine(String label, ToLongFunction<DeliveryCounts> pick, DeliveryStats delivery) {
		return label + ": sent " + pick.applyAsLong(delivery.sent()) + ", queued " + pick.applyAsLong(delivery.queued())
			+ ", in flight " + pick.applyAsLong(delivery.inFlight()) + ", dropped " + pick.applyAsLong(delivery.dropped());
	}
}
