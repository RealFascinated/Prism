package cc.fascinated.prism.analytics.ingest.commit;

import cc.fascinated.prism.analytics.clickhouse.sql.ClickHouseFailures;
import cc.fascinated.prism.analytics.clickhouse.write.ClickHouseInserter;
import cc.fascinated.prism.analytics.clickhouse.write.EncodedRows;
import cc.fascinated.prism.analytics.ingest.clickhouse.EventWriter;
import cc.fascinated.prism.analytics.ingest.commit.IngestGroupLog.StoredGroup;
import cc.fascinated.prism.common.exception.ApiException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Moves a group from the commit log into ClickHouse: the rows, then the ledger, then out of the log. Every step can be
 * repeated, because the rows keep their number and deduplication token, so a group a crash or an outage left in the log
 * is finished by running the same steps again.
 */
@Component
public class IngestGroupWriter {

	private static final Logger LOGGER = LoggerFactory.getLogger(IngestGroupWriter.class);
	private static final int WRITE_ATTEMPTS = 2;
	private static final long ABANDONED_SECONDS = 60;

	private final ClickHouseInserter inserter;
	private final IngestLedger ledger;
	private final IngestGroupLog groupLog;

	public IngestGroupWriter(ClickHouseInserter inserter, IngestLedger ledger, IngestGroupLog groupLog) {
		this.inserter = inserter;
		this.ledger = ledger;
		this.groupLog = groupLog;
	}

	/**
	 * Writes the rows of a group that is in the log. From here on the group cannot be lost: whatever is still missing for
	 * it is finished from the log.
	 *
	 * @param group the group
	 * @throws ApiException 503 {@code ingest_unavailable} when ClickHouse cannot take the rows now, 503
	 *                      {@code server_busy} when every ingest connection is in use; a failure that is
	 *                      {@link ClickHouseFailures#isRejectedData rejected data} never succeeds later
	 */
	public void write(StoredGroup group) {
		EncodedRows rows = new EncodedRows(group.payload(), group.payload().length, group.rows());
		for (int attempt = 1; ; attempt++) {
			try {
				inserter.insertGroup("events", EventWriter.COLUMNS, rows, "group-" + group.id());
				return;
			} catch (ApiException failure) {
				if (attempt == WRITE_ATTEMPTS || !ClickHouseFailures.INGEST_UNAVAILABLE.equals(failure.getCode())
					|| ClickHouseFailures.isRejectedData(failure)) {
					throw failure;
				}
				LOGGER.warn("Insert of ingest group {} failed, trying once more", group.id());
			}
		}
	}

	/**
	 * Records the batches of written groups and takes the groups out of the log. When that fails they stay in the log, and
	 * finishing them later stores nothing twice.
	 *
	 * @param groups the written groups
	 * @throws RuntimeException when the groups are still in the log
	 */
	public void close(List<StoredGroup> groups) {
		ledger.record(groups);
		groupLog.close(groups.stream().map(StoredGroup::id).toList());
	}

	/**
	 * Finishes every group that has been in the log for so long that nobody can still be writing it.
	 *
	 * @throws ApiException 503 when ClickHouse cannot take a group now
	 */
	public void finishAbandoned() {
		groupLog.findUnfinished(ABANDONED_SECONDS).forEach(this::finish);
	}

	/**
	 * Finishes every group in the log, also one that is being written. For a moment when nothing is accepted.
	 *
	 * @throws ApiException 503 when ClickHouse cannot take a group now
	 */
	public void finishAll() {
		groupLog.findUnfinished(0).forEach(this::finish);
	}

	/**
	 * Writes a group again from the log. A group ClickHouse refuses for good is dropped: its requests were never told it
	 * was stored.
	 *
	 * @param id the number of the group, which may have left the log
	 * @throws ApiException 503 when ClickHouse cannot take the group now
	 */
	public void finish(long id) {
		StoredGroup group = groupLog.find(id).orElse(null);
		if (group == null) {
			return;
		}
		try {
			write(group);
			close(List.of(group));
			LOGGER.info("Finished ingest group {} of {} rows from the log", id, group.rows());
		} catch (ApiException failure) {
			if (!ClickHouseFailures.isRejectedData(failure)) {
				throw failure;
			}
			LOGGER.error("Dropping ingest group {}: ClickHouse refuses its rows", id, failure);
			groupLog.close(List.of(id));
		}
	}
}
