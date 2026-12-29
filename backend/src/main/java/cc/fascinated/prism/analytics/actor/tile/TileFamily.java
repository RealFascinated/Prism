package cc.fascinated.prism.analytics.actor.tile;

import java.util.concurrent.TimeUnit;

/**
 * What a tile counts. Every count is a sum over actors, so a change of one actor is stored by taking away what the actor
 * counted before and adding what it counts now. A range that is still running is only counted where it began and in
 * {@link #OPEN}; a reader adds what the running ranges count up to the instant it answers for, so nothing has to be
 * written while time passes.
 */
public enum TileFamily {
	/**
	 * How many more actors were connected after an instant than before it, with an actor counted once however many of its
	 * sessions overlap. A slot is an hour since 1970 and an item the milliseconds into it.
	 */
	STEPS(1, 0),
	/**
	 * What the steps of each hour of a day come to, worked out from {@link #STEPS}. Items are {@code hour * 4} plus one of
	 * {@link #NET}, {@link #NET_AT_START}, {@link #PEAK} and {@link #PEAK_OFFSET}.
	 */
	PEAKS(2, 1),
	/** The highest level of each day above the one it began with, worked out from {@link #PEAKS}. An item is a day. */
	HIGHEST(3, Integer.MAX_VALUE),
	/** How many actors were connected across the midnight a day begins with, without running ranges. An item is a day. */
	CROSSINGS(4, 64),
	/**
	 * How many actors were connected in an hour, without a running range and without anything else of its actor in the hour it
	 * began. An item is an hour since 1970.
	 */
	TOUCHES(5, 16),
	/**
	 * The time spent on a day, added up over sessions. Items are {@code day * 4} plus one of {@link #CONNECTED},
	 * {@link #ACTIVE} and {@link #MEASURED}. Active time is complete; the other two leave out running ranges.
	 */
	TIME(6, 32),
	/** The ranges that are still running. Items are {@code start * 4} plus one of the {@code OPEN_} constants. */
	OPEN(7, Integer.MAX_VALUE),
	/**
	 * The days actors were seen on. Items are {@code day * GAP_STRIDE} plus the days until the actor was seen again, or
	 * {@link #NO_DAY}; and once per actor the first day plus 0.
	 */
	DAYS(8, 32),
	/** Entries by day. Items are {@code day * 2} for all of them and {@code day * 2 + 1} for actors that entered first on it. */
	ENTRIES(9, 32),
	/**
	 * On which days after its first an actor was seen. Items are {@code first * GAP_STRIDE + days later}, in the slot of
	 * the first.
	 */
	COHORT(10, 8),
	/**
	 * Sessions by the day they began. Items are {@code day * SESSION_STRIDE} plus one of the {@code SESSIONS_} constants, or
	 * plus {@link #SESSIONS_OF_LENGTH} and the {@link #lengthClass} of a session that ended.
	 */
	SESSIONS(11, 32),
	/**
	 * The actors that began a session on a day, not counting sessions without their join. Items are {@code day * GAP_STRIDE}
	 * plus the days since the actor did so before, or {@link #NO_DAY}.
	 */
	STARTERS(12, 16),
	/**
	 * The first session each actor began on a day. Items are {@code (day * GAP_STRIDE + days since the actor's session
	 * before, or NO_DAY) * FIRST_STRIDE + class}, the class being {@link #FIRST_CENSORED}, {@link #FIRST_OPEN} or
	 * {@code FIRST_ENDED + 2 * length class}, one more when the end is estimated.
	 */
	FIRST_SESSIONS(13, 8),
	/**
	 * The connected milliseconds of the ended sessions that began on a day. A slot is a {@link #lengthClass} and a day, see
	 * {@link #lengthSlot}, so the sessions of similar length on many days are in slots that follow each other.
	 */
	LENGTHS(14, 1),
	/**
	 * On which days an actor was seen, by where it came from. Items are {@code first * GAP_STRIDE + days later}, the first
	 * day itself being 0 days later, in the slot of the first. Only all days and {@link #ACTIVITY_DAYS} are counted so.
	 */
	SPLIT_COHORT(15, 32),
	/**
	 * When actors were first seen, or for a partition first connected, over all of them and by where they came from. An
	 * item is a day, which can be older than what else is kept.
	 */
	FIRST(16, 32),
	/** The same with an instant: a slot is a day and an item the milliseconds into it. */
	FIRST_AT(17, 1);

	public static final int NET = 0;
	public static final int NET_AT_START = 1;
	public static final int PEAK = 2;
	public static final int PEAK_OFFSET = 3;
	public static final int PEAKS_STRIDE = 4;

	public static final int CONNECTED = 0;
	public static final int ACTIVE = 1;
	public static final int MEASURED = 2;
	public static final int TIME_STRIDE = 4;

	/** The time an actor is connected, whatever sessions it has. */
	public static final int OPEN_ACTOR = 0;
	/** The connected range of one session. */
	public static final int OPEN_SESSION = 1;
	/** The connected range of one session on a stream that reports active time. */
	public static final int OPEN_MEASURED_SESSION = 2;
	public static final int OPEN_STRIDE = 4;

	/** Sessions that began with their join. */
	public static final int SESSIONS_JOINED = 0;
	public static final int SESSIONS_ESTIMATED = 1;
	public static final int SESSIONS_OPEN = 2;
	public static final int SESSIONS_CENSORED = 3;
	public static final int SESSIONS_ENDED_MILLIS = 4;
	public static final int SESSIONS_OF_LENGTH = 8;
	public static final int SESSION_STRIDE = 64;

	public static final int FIRST_CENSORED = 0;
	public static final int FIRST_OPEN = 1;
	public static final int FIRST_ENDED = 2;
	public static final int FIRST_STRIDE = 64;

	public static final long GAP_STRIDE = 1 << 16;
	/** The gap where there is no other day. */
	public static final int NO_DAY = (1 << 16) - 1;

	/** The selection of all sessions, or of every day an actor was seen on a stream. */
	public static final int EVERYTHING = 0;
	/** The selection of the days with an activity event. */
	public static final int ACTIVITY_DAYS = -1;

	public static final int LENGTH_CLASSES = 32;

	private final int code;
	private final int daysPerSlot;

	TileFamily(int code, int daysPerSlot) {
		this.code = code;
		this.daysPerSlot = daysPerSlot;
	}

	/**
	 * @param stream the position of a stream in the kind's rules
	 * @return the selection of the stream's sessions, or of the days an actor was seen on it
	 */
	public static int selectionOfStream(int stream) {
		return stream + 1;
	}

	/**
	 * @param selection which days count
	 * @return whether {@link #SPLIT_COHORT} has them
	 */
	public static boolean hasSplits(int selection) {
		return selection == EVERYTHING || selection == ACTIVITY_DAYS;
	}

	/**
	 * @param length the connected milliseconds of a session
	 * @return the magnitude of the length: every length of a class is shorter than all of the next one
	 */
	public static int lengthClass(long length) {
		return Math.min(LENGTH_CLASSES - 1, Long.SIZE - Long.numberOfLeadingZeros(length));
	}

	/**
	 * @param lengthClass a {@link #lengthClass}
	 * @param day         the day the sessions began on
	 * @return the slot of {@link #LENGTHS} for them
	 */
	public static int lengthSlot(int lengthClass, long day) {
		return (int) (lengthClass * GAP_STRIDE + day);
	}

	/**
	 * @return whether slots are about some days, and nobody asks for those before the oldest kept one
	 */
	boolean isLimitedToKeptDays() {
		return daysPerSlot != Integer.MAX_VALUE && this != FIRST && this != FIRST_AT;
	}

	/**
	 * @return what the family is stored as
	 */
	int code() {
		return code;
	}

	/**
	 * @param day a day since 1970
	 * @return the first slot that holds something of the day, for {@link #LENGTHS} without its length class
	 */
	public int firstSlotOf(long day) {
		return this == STEPS ? (int) TimeUnit.DAYS.toHours(day) : (int) (day / daysPerSlot);
	}

	/**
	 * @param day a day since 1970
	 * @return the last slot that holds something of the day, for {@link #LENGTHS} without its length class
	 */
	public int lastSlotOf(long day) {
		return this == STEPS ? firstSlotOf(day + 1) - 1 : firstSlotOf(day);
	}
}
