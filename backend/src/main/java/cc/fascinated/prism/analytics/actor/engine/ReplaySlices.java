package cc.fascinated.prism.analytics.actor.engine;

import cc.fascinated.prism.common.time.UtcDays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;

/**
 * Cuts the time a rebuild replays into slices that are read one by one. Cutting by the number of events and not by time
 * bounds the memory of a slice, however unevenly the events are spread.
 */
final class ReplaySlices {

	/**
	 * Finds where the slices start. Each ends where the next one starts. An hour with too many events for one slice is cut
	 * evenly.
	 *
	 * @param fromMs         the oldest event time to replay, in epoch milliseconds
	 * @param liveMs         the event time the rebuild closes sessions at; the last slice starts there and has no end
	 * @param eventsByHour   the number of events by the start of their hour in epoch milliseconds
	 * @param eventsPerSlice how many events a slice should have at most, which holds as far as the events of an hour are
	 *                       spread evenly
	 * @return the start of every slice, ascending, in epoch milliseconds
	 */
	static List<Long> starts(long fromMs, long liveMs, SortedMap<Long, Long> eventsByHour, long eventsPerSlice) {
		List<Long> starts = new ArrayList<>();
		if (fromMs < liveMs) {
			starts.add(fromMs);
		}
		long events = 0;
		for (Map.Entry<Long, Long> hour : eventsByHour.subMap(fromMs - UtcDays.HOUR_MILLIS + 1, liveMs).entrySet()) {
			if (events > 0 && events + hour.getValue() > eventsPerSlice && hour.getKey() > fromMs) {
				starts.add(hour.getKey());
				events = 0;
			}
			events += hour.getValue();
			long pieces = Math.min(UtcDays.HOUR_MILLIS, Math.ceilDiv(hour.getValue(), eventsPerSlice));
			for (long piece = 1; piece < pieces; piece++) {
				long start = hour.getKey() + UtcDays.HOUR_MILLIS * piece / pieces;
				if (start > fromMs && start < liveMs) {
					starts.add(start);
					events = hour.getValue() / pieces;
				}
			}
		}
		starts.add(liveMs);
		return starts;
	}
}
