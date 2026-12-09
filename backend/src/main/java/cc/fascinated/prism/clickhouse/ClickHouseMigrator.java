package cc.fascinated.prism.clickhouse;

import cc.fascinated.prism.common.security.HashUtils;
import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Small in-house schema migrator for ClickHouse (Flyway has no maintained ClickHouse support).
 *
 * <p>Migrations are files named {@code V<version>__<description>.sql}. Each file holds exactly one SQL statement
 * (a trailing {@code ;} is allowed), so a failed migration can never leave a half-applied file behind; ClickHouse DDL
 * is not transactional. Files are applied in version order and recorded in the {@code schema_migrations} table
 * (version, SHA-256 checksum, applied time), which this class creates itself.
 *
 * <p>Startup fails when an applied file's checksum changed, when an applied version has no file any more, or when a
 * pending file has a lower version than an applied one. A single instance is assumed to run migrations; there is no
 * locking.
 */
public class ClickHouseMigrator {

	public static final String DEFAULT_LOCATION_PATTERN = "classpath:db/migration/clickhouse/V*.sql";

	private static final Logger LOGGER = LoggerFactory.getLogger(ClickHouseMigrator.class);
	private static final Pattern FILE_NAME = Pattern.compile("V(\\d+)__.+\\.sql");

	private final Client client;
	private final String locationPattern;

	public ClickHouseMigrator(Client client, String locationPattern) {
		this.client = client;
		this.locationPattern = locationPattern;
	}

	/**
	 * Validates already applied migrations against the files and applies the pending ones in order.
	 *
	 * @throws IllegalStateException if validation fails or a migration cannot be applied
	 */
	public void migrate() {
		Map<Integer, Migration> migrations = loadMigrations();
		client.execute("""
			CREATE TABLE IF NOT EXISTS schema_migrations
			(
				version    UInt32,
				checksum   String,
				applied_at DateTime64(3, 'UTC') DEFAULT now64(3)
			)
			ENGINE = MergeTree
			ORDER BY version
			""").join();

		Map<Integer, String> applied = new TreeMap<>();
		for (GenericRecord record : client.queryAll("SELECT version, checksum FROM schema_migrations")) {
			applied.put(record.getInteger("version"), record.getString("checksum"));
		}

		int latestApplied = 0;
		for (Map.Entry<Integer, String> entry : applied.entrySet()) {
			Migration migration = migrations.get(entry.getKey());
			if (migration == null) {
				throw new IllegalStateException("ClickHouse migration V" + entry.getKey() + " is applied but its file is missing");
			}
			if (!migration.checksum().equals(entry.getValue())) {
				throw new IllegalStateException("ClickHouse migration V" + entry.getKey() + " (" + migration.fileName()
					+ ") changed after it was applied");
			}
			latestApplied = entry.getKey();
		}

		for (Migration migration : migrations.values()) {
			if (applied.containsKey(migration.version())) {
				continue;
			}
			if (migration.version() < latestApplied) {
				throw new IllegalStateException("ClickHouse migration " + migration.fileName()
					+ " is out of order: V" + latestApplied + " is already applied");
			}
			LOGGER.info("Applying ClickHouse migration {}", migration.fileName());
			client.execute(migration.statement()).join();
			// Version and checksum are an integer and a hex string, so inlining them is injection-safe.
			client.execute("INSERT INTO schema_migrations (version, checksum) VALUES (" + migration.version()
				+ ", '" + migration.checksum() + "')").join();
		}
	}

	private Map<Integer, Migration> loadMigrations() {
		Resource[] resources;
		try {
			resources = new PathMatchingResourcePatternResolver().getResources(locationPattern);
		} catch (IOException exception) {
			throw new UncheckedIOException("Cannot list ClickHouse migrations at " + locationPattern, exception);
		}

		Map<Integer, Migration> migrations = new TreeMap<>();
		List<Resource> sorted = new ArrayList<>(List.of(resources));
		sorted.sort(Comparator.comparing(Resource::getFilename));
		for (Resource resource : sorted) {
			String fileName = resource.getFilename();
			Matcher matcher = FILE_NAME.matcher(fileName);
			if (!matcher.matches()) {
				throw new IllegalStateException("Invalid ClickHouse migration file name: " + fileName);
			}
			int version = Integer.parseInt(matcher.group(1));
			String content;
			try {
				content = resource.getContentAsString(StandardCharsets.UTF_8);
			} catch (IOException exception) {
				throw new UncheckedIOException("Cannot read ClickHouse migration " + fileName, exception);
			}
			String statement = content.strip().replaceFirst(";$", "");
			Migration previous = migrations.put(version, new Migration(version, fileName, statement, HashUtils.sha256Hex(content)));
			if (previous != null) {
				throw new IllegalStateException("Duplicate ClickHouse migration version V" + version);
			}
		}
		return migrations;
	}

	private record Migration(int version, String fileName, String statement, String checksum) {
	}
}
