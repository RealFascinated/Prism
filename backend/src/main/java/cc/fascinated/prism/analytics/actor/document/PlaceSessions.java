package cc.fascinated.prism.analytics.actor.document;

import cc.fascinated.prism.analytics.actor.document.TrackedSession.Key;
import cc.fascinated.prism.analytics.actor.service.session.SessionInterval.CloseReason;
import cc.fascinated.prism.common.time.TimeRanges.Range;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The sessions of an actor at one place in the order they began, held in plain arrays because an actor can have
 * thousands. The ranges of all sessions follow each other as pairs of start and end; {@code connectedEnds[i]} and
 * {@code activeEnds[i]} are the numbers of ranges up to and including session {@code i}.
 *
 * @param starts        when each session began, in epoch milliseconds
 * @param ends          when each ended, {@link TrackedSession#RUNNING} while it is connected
 * @param streams       the stream of each, empty for a kind without streams
 * @param flags         {@link #CENSORED}, {@link #ESTIMATED} and {@link #LIVE}
 * @param reasons       why each ended
 * @param connectedEnds how many connected ranges there are up to each session
 * @param activeEnds    how many active ranges there are up to each session
 * @param connected     the connected ranges
 * @param active        the active ranges
 */
public record PlaceSessions(long[] starts, long[] ends, String[] streams, byte[] flags, CloseReason[] reasons,
	int[] connectedEnds, int[] activeEnds, long[] connected, long[] active) {
	/** The session began without its join. */
	public static final int CENSORED = 1;
	/** The end of the session was inferred. */
	public static final int ESTIMATED = 2;
	/** Later events or time alone can still change the session. */
	public static final int LIVE = 4;

	private static final long SESSION_BYTES = 33;

	public static final PlaceSessions NONE = new PlaceSessions(new long[0], new long[0], new String[0], new byte[0],
		new CloseReason[0], new int[0], new int[0], new long[0], new long[0]);

	/**
	 * @param sessions sessions of one place in the order they began
	 * @return them as arrays
	 */
	static PlaceSessions of(Collection<TrackedSession> sessions) {
		return NONE.append(0, sessions);
	}

	public int size() {
		return starts.length;
	}

	long bytes() {
		return SESSION_BYTES * size() + Long.BYTES * (long) (connected.length + active.length);
	}

	/**
	 * @param session the position of a session
	 * @return whether later events or time alone can still change it
	 */
	public boolean isLive(int session) {
		return (flags[session] & LIVE) != 0;
	}

	/**
	 * @param session the position of a session
	 * @return the position of its first connected range
	 */
	public int firstConnected(int session) {
		return session == 0 ? 0 : connectedEnds[session - 1];
	}

	/**
	 * @param session the position of a session
	 * @return the position of its first active range
	 */
	public int firstActive(int session) {
		return session == 0 ? 0 : activeEnds[session - 1];
	}

	/**
	 * @param session the position of the session
	 * @return a copy of when the actor was connected in it, as start and end pairs
	 */
	public long[] connectedOf(int session) {
		return Arrays.copyOfRange(connected, 2 * firstConnected(session), 2 * connectedEnds[session]);
	}

	/**
	 * @param session the position of the session
	 * @return a copy of when the actor was active in it, as start and end pairs
	 */
	public long[] activeOf(int session) {
		return Arrays.copyOfRange(active, 2 * firstActive(session), 2 * activeEnds[session]);
	}

	/**
	 * Adds up the time in some ranges.
	 *
	 * @param ranges pairs of start and end
	 * @param from   the position of the first range
	 * @param until  the position after the last one
	 * @return the milliseconds
	 */
	public static long total(long[] ranges, int from, int until) {
		long total = 0;
		for (int range = from; range < until; range++) {
			total += ranges[2 * range + 1] - ranges[2 * range];
		}
		return total;
	}

	/**
	 * Compares what sessions count, which leaves out why they ended.
	 *
	 * @param other the sessions of the same place at another time
	 * @return the position of the first session that is not the same in both, -1 when there is none
	 */
	public int firstDifference(PlaceSessions other) {
		int first = earlier(Integer.MAX_VALUE, Arrays.mismatch(starts, other.starts));
		first = earlier(first, Arrays.mismatch(ends, other.ends));
		first = earlier(first, Arrays.mismatch(streams, other.streams));
		first = earlier(first, Arrays.mismatch(flags, other.flags));
		first = earlier(first, Arrays.mismatch(connectedEnds, other.connectedEnds));
		first = earlier(first, Arrays.mismatch(activeEnds, other.activeEnds));
		first = earlier(first, sessionOf(connectedEnds, Arrays.mismatch(connected, other.connected)));
		first = earlier(first, sessionOf(activeEnds, Arrays.mismatch(active, other.active)));
		return first == Integer.MAX_VALUE ? -1 : first;
	}

	private static int earlier(int first, int mismatch) {
		return mismatch < 0 ? first : Math.min(first, mismatch);
	}

	private static int sessionOf(int[] ends, int bound) {
		if (bound < 0) {
			return -1;
		}
		int session = 0;
		while (session < ends.length && ends[session] <= bound / 2) {
			session++;
		}
		return session;
	}

	/**
	 * @param other the sessions of the same place at another time
	 * @return whether both are written the same, which says nothing about the active time of a session that still runs
	 */
	boolean hasSameRow(PlaceSessions other) {
		if (!differsOnlyInActivity(other) || !Arrays.equals(reasons, other.reasons)) {
			return false;
		}
		for (int session = 0; session < size(); session++) {
			if (!isLive(session) && !hasSameActivity(session, other, session)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @param session      the position of a session
	 * @param other        the sessions of the same place at another time
	 * @param otherSession the position of a session there
	 * @return whether both were active in the same ranges
	 */
	boolean hasSameActivity(int session, PlaceSessions other, int otherSession) {
		return Arrays.equals(active, 2 * firstActive(session), 2 * activeEnds[session],
			other.active, 2 * other.firstActive(otherSession), 2 * other.activeEnds[otherSession]);
	}

	/**
	 * @param other the sessions of the same place at another time
	 * @return whether the active ranges are all that may differ
	 */
	public boolean differsOnlyInActivity(PlaceSessions other) {
		return Arrays.equals(starts, other.starts) && Arrays.equals(ends, other.ends) && Arrays.equals(flags, other.flags)
			&& Arrays.equals(streams, other.streams) && Arrays.equals(connectedEnds, other.connectedEnds)
			&& Arrays.equals(connected, other.connected);
	}

	/**
	 * @param activityOf the active ranges of the sessions that still run, as pairs of start and end by session start
	 * @return the sessions with those ranges
	 */
	PlaceSessions withActivity(Map<Long, long[]> activityOf) {
		int[] nextEnds = new int[size()];
		long[] nextActive = new long[active.length + activityOf.values().stream().mapToInt((ranges) -> ranges.length).sum()];
		int length = 0;
		for (int session = 0; session < size(); session++) {
			long[] running = isLive(session) ? activityOf.get(starts[session]) : null;
			if (running != null) {
				System.arraycopy(running, 0, nextActive, length, running.length);
				length += running.length;
			} else {
				int first = 2 * firstActive(session);
				System.arraycopy(active, first, nextActive, length, 2 * activeEnds[session] - first);
				length += 2 * activeEnds[session] - first;
			}
			nextEnds[session] = length / 2;
		}
		return new PlaceSessions(starts, ends, streams, flags, reasons, connectedEnds, nextEnds, connected,
			Arrays.copyOf(nextActive, length));
	}

	TrackedSession get(PlaceKey place, int index) {
		return new TrackedSession(new Key(place, starts[index]), isLive(index),
			streams[index], ends[index], ranges(connected, firstConnected(index), connectedEnds[index]),
			ranges(active, firstActive(index), activeEnds[index]), reasons[index], (flags[index] & CENSORED) != 0,
			(flags[index] & ESTIMATED) != 0);
	}

	private static List<Range> ranges(long[] bounds, int from, int until) {
		if (from == until) {
			return List.of();
		}
		List<Range> ranges = new ArrayList<>(until - from);
		for (int range = from; range < until; range++) {
			ranges.add(new Range(bounds[2 * range], bounds[2 * range + 1]));
		}
		return List.copyOf(ranges);
	}

	/**
	 * Replaces some sessions, leaving those before the first of them as they are.
	 *
	 * @param place    the place
	 * @param replaced for each start the session that begins then from now on, or {@code null} for none
	 * @return the sessions with the replacements
	 */
	PlaceSessions with(PlaceKey place, TreeMap<Long, TrackedSession> replaced) {
		int found = Arrays.binarySearch(starts, replaced.firstKey());
		int kept = found >= 0 ? found : -found - 1;
		TreeMap<Long, TrackedSession> later = new TreeMap<>();
		for (int index = kept; index < size(); index++) {
			later.put(starts[index], get(place, index));
		}
		for (Map.Entry<Long, TrackedSession> replacement : replaced.entrySet()) {
			if (replacement.getValue() == null) {
				later.remove(replacement.getKey());
			} else {
				later.put(replacement.getKey(), replacement.getValue());
			}
		}
		return append(kept, later.values());
	}

	private PlaceSessions append(int kept, Collection<TrackedSession> added) {
		int count = kept + added.size();
		int connectedCount = firstConnected(kept);
		int activeCount = firstActive(kept);
		int ranges = connectedCount;
		int activeRanges = activeCount;
		for (TrackedSession session : added) {
			ranges += session.connected().size();
			activeRanges += session.active().size();
		}
		PlaceSessions next = new PlaceSessions(copy(starts, kept, count), copy(ends, kept, count), new String[count],
			new byte[count], new CloseReason[count], new int[count], new int[count],
			copy(connected, 2 * connectedCount, 2 * ranges), copy(active, 2 * activeCount, 2 * activeRanges));
		System.arraycopy(streams, 0, next.streams, 0, kept);
		System.arraycopy(flags, 0, next.flags, 0, kept);
		System.arraycopy(reasons, 0, next.reasons, 0, kept);
		System.arraycopy(connectedEnds, 0, next.connectedEnds, 0, kept);
		System.arraycopy(activeEnds, 0, next.activeEnds, 0, kept);
		int index = kept;
		for (TrackedSession session : added) {
			next.starts[index] = session.key().startedAt();
			next.ends[index] = session.endedAt();
			next.streams[index] = session.streamId();
			next.flags[index] = (byte) ((session.leftCensored() ? CENSORED : 0) | (session.estimated() ? ESTIMATED : 0)
				| (session.live() ? LIVE : 0));
			next.reasons[index] = session.closeReason();
			connectedCount = put(session.connected(), next.connected, connectedCount);
			activeCount = put(session.active(), next.active, activeCount);
			next.connectedEnds[index] = connectedCount;
			next.activeEnds[index] = activeCount;
			index++;
		}
		return next;
	}

	private static long[] copy(long[] values, int kept, int length) {
		long[] copy = new long[length];
		System.arraycopy(values, 0, copy, 0, kept);
		return copy;
	}

	private static int put(List<Range> ranges, long[] target, int position) {
		int next = position;
		for (Range range : ranges) {
			target[2 * next] = range.start();
			target[2 * next + 1] = range.end();
			next++;
		}
		return next;
	}

	/**
	 * @param place the place
	 * @param floorMs an instant in epoch milliseconds
	 * @return the sessions that did not end before it
	 */
	PlaceSessions from(PlaceKey place, long floorMs) {
		boolean allKept = true;
		for (int index = 0; index < size() && starts[index] < floorMs; index++) {
			allKept &= ends[index] >= floorMs;
		}
		if (allKept) {
			return this;
		}
		List<TrackedSession> kept = new ArrayList<>(size());
		for (int index = 0; index < size(); index++) {
			if (ends[index] >= floorMs) {
				kept.add(get(place, index));
			}
		}
		return of(kept);
	}
}
