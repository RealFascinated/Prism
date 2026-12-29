package cc.fascinated.prism.analytics.actor.config;

import com.clickhouse.client.api.command.CommandSettings;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Timing and limits of the actor engine, bound from {@code prism.actor-build}.
 *
 * @param asyncFlushAllowance how long an accepted write may take to be stored: the ingest queue timeout, the linger and
 *                            the insert timeouts together
 * @param tickInterval how often new events are published
 * @param leaseLifetime how long a backend that stopped answering keeps the engine from starting elsewhere
 * @param readerLifetime the longest one answer may keep reading a replaced version, which is deleted after this time
 * @param statementTimeout how long a statement that works on a whole kind may run
 * @param maxThreads the threads such a statement may use
 * @param maxMemory the memory such a statement may use
 * @param rebuildMemory about how much of the heap a rebuild may take, whatever the project holds; with less it reads the
 *                      events more often; catching up may take a quarter as much, twice
 * @param groupsPerRead how many ingest groups are read at once to catch up
 */
@ConfigurationProperties("prism.actor-build")
public record ActorBuildProperties(
	@DefaultValue("60s") Duration asyncFlushAllowance,
	@DefaultValue("5s") Duration tickInterval,
	@DefaultValue("30s") Duration leaseLifetime,
	@DefaultValue("15m") Duration readerLifetime,
	@DefaultValue("10m") Duration statementTimeout,
	@DefaultValue("2") int maxThreads,
	@DefaultValue("2GB") DataSize maxMemory,
	@DefaultValue("512MB") DataSize rebuildMemory,
	@DefaultValue("50") int groupsPerRead) {

	/** The part of {@code rebuildMemory} that the events of catching up may take. */
	private static final int EVENTS_SHARE = 4;
	private static final int EVENT_BYTES = 170;

	/**
	 * Tells how many events may be in memory at once to catch up, beside those of a rebuild.
	 *
	 * @return the number of events
	 */
	public long eventsAtOnce() {
		return rebuildMemory.toBytes() / EVENTS_SHARE / EVENT_BYTES;
	}

	/**
	 * Makes the settings of a statement that works on a whole kind. The client waits as long for it as the server lets it
	 * run, so neither goes on without the other.
	 *
	 * @return new settings with the limits
	 */
	public CommandSettings statementSettings() {
		CommandSettings settings = new CommandSettings();
		settings.setOption("socket_timeout", statementTimeout.toMillis());
		settings.serverSetting("max_execution_time", Long.toString(statementTimeout.toSeconds()));
		settings.serverSetting("use_statistics", "0");
		settings.serverSetting("use_uncompressed_cache", "0");
		settings.serverSetting("max_threads", Integer.toString(maxThreads));
		settings.serverSetting("max_memory_usage", Long.toString(maxMemory.toBytes()));
		return settings;
	}
}
