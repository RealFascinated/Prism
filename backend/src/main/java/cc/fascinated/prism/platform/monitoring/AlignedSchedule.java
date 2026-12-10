package cc.fascinated.prism.platform.monitoring;

import com.github.kagkarlsson.scheduler.task.ExecutionComplete;
import com.github.kagkarlsson.scheduler.task.schedule.Schedule;
import java.io.Serializable;
import java.time.Duration;
import java.time.Instant;

/**
 * Runs on every multiple of a period since the epoch. Unlike a fixed delay, the runs do not drift by the scheduler's
 * polling lag or the run time, so there is exactly one run per period and a restart rejoins the same grid.
 */
public final class AlignedSchedule implements Schedule, Serializable {

	private static final long serialVersionUID = 1L;

	private final long periodMillis;

	public AlignedSchedule(Duration period) {
		this.periodMillis = period.toMillis();
	}

	@Override
	public Instant getNextExecutionTime(ExecutionComplete executionComplete) {
		return nextBoundary(executionComplete.getTimeDone());
	}

	@Override
	public Instant getInitialExecutionTime(Instant now) {
		return nextBoundary(now);
	}

	@Override
	public boolean isDeterministic() {
		return true;
	}

	private Instant nextBoundary(Instant after) {
		return Instant.ofEpochMilli((after.toEpochMilli() / periodMillis + 1) * periodMillis);
	}
}
