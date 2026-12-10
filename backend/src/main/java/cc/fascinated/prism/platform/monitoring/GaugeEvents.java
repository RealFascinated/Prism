package cc.fascinated.prism.platform.monitoring;

import cc.fascinated.prism.analytics.ingest.validation.ValidatedEvent;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Builds the gauge events the instance collectors publish: one event per figure, the figure as the value and no
 * properties.
 */
final class GaugeEvents {

	/**
	 * Adds a gauge event unless the figure cannot be shown (not a number, infinite or negative).
	 *
	 * @param events the list to add to
	 * @param eventName name of the event
	 * @param now time written on the event
	 * @param value the figure
	 */
	static void add(List<ValidatedEvent> events, String eventName, Instant now, double value) {
		add(events, eventName, now, value, Map.of());
	}

	/**
	 * Adds a gauge event that carries properties, such as the disk the figure belongs to, unless the figure cannot be
	 * shown.
	 *
	 * @param events the list to add to
	 * @param eventName name of the event
	 * @param now time written on the event
	 * @param value the figure
	 * @param properties the labels of the figure
	 */
	static void add(List<ValidatedEvent> events, String eventName, Instant now, double value,
		Map<String, Object> properties) {
		if (Double.isNaN(value) || Double.isInfinite(value) || value < 0) {
			return;
		}
		events.add(new ValidatedEvent(eventName, now, Math.round(value * 1000.0) / 1000.0, "", properties));
	}
}
