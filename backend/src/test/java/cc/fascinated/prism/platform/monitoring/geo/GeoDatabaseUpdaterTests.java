package cc.fascinated.prism.platform.monitoring.geo;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.common.geo.CountryDatabase;
import cc.fascinated.prism.common.geo.GeoAvailability;
import cc.fascinated.prism.common.geo.GeoProperties;
import cc.fascinated.prism.support.SyntheticCountryDatabase;
import cc.fascinated.prism.support.SyntheticCountryDatabase.Network;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class GeoDatabaseUpdaterTests {

	private static final Clock NOW = Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC);

	@TempDir
	Path directory;

	/**
	 * Serves a fixed archive and counts how often it is downloaded.
	 */
	private static final class FakeArchiveSource implements GeoArchiveSource {

		private final byte[] archive;
		private final String checksum;
		private final AtomicInteger checksumChecks = new AtomicInteger();
		private final AtomicInteger downloads = new AtomicInteger();

		FakeArchiveSource(byte[] archive, String checksum) {
			this.archive = archive;
			this.checksum = checksum;
		}

		@Override
		public String fetchChecksum() {
			checksumChecks.incrementAndGet();
			return checksum + "  GeoLite2-Country.tar.gz\n";
		}

		@Override
		public InputStream openArchive() {
			downloads.incrementAndGet();
			return new ByteArrayInputStream(archive);
		}
	}

	/**
	 * Ways a download can be bad; each must leave the installed database untouched and record the error.
	 */
	private enum BadDownload {
		CHECKSUM_MISMATCH,
		TRUNCATED_ARCHIVE,
		ANOTHER_EDITION,
		DATABASE_TOO_OLD
	}

	private byte[] archiveWithDatabase(String databaseType, long buildEpochSeconds) throws Exception {
		Path databaseFile = directory.resolve("synthetic.mmdb");
		SyntheticCountryDatabase.write(databaseFile, databaseType, buildEpochSeconds,
			List.of(new Network("8.8.8.0/24", "US")));
		byte[] database = Files.readAllBytes(databaseFile);
		Files.delete(databaseFile);
		ByteArrayOutputStream compressed = new ByteArrayOutputStream();
		try (OutputStream gzip = new GZIPOutputStream(compressed);
			TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip)) {
			TarArchiveEntry entry = new TarArchiveEntry("GeoLite2-Country_20261210/GeoLite2-Country.mmdb");
			entry.setSize(database.length);
			tar.putArchiveEntry(entry);
			tar.write(database);
			tar.closeArchiveEntry();
		}
		return compressed.toByteArray();
	}

	private static String sha256(byte[] bytes) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
	}

	private GeoDatabaseUpdater updater(GeoArchiveSource source, CountryDatabase database, boolean withKey) {
		GeoProperties properties = new GeoProperties(true, directory, withKey ? "1" : null, withKey ? "key" : null);
		return new GeoDatabaseUpdater(properties, source, database, NOW);
	}

	private CountryDatabase database() {
		return new CountryDatabase(new GeoProperties(true, directory, "1", "key"), NOW);
	}

	private FakeArchiveSource badSource(BadDownload kind) throws Exception {
		Instant recent = Instant.parse("2026-12-10T00:00:00Z");
		return switch (kind) {
			case CHECKSUM_MISMATCH -> new FakeArchiveSource(
				archiveWithDatabase(CountryDatabase.EDITION, recent.getEpochSecond()), "0".repeat(64));
			case TRUNCATED_ARCHIVE -> {
				byte[] archive = archiveWithDatabase(CountryDatabase.EDITION, recent.getEpochSecond());
				byte[] truncated = Arrays.copyOf(archive, archive.length / 2);
				yield new FakeArchiveSource(truncated, sha256(truncated));
			}
			case ANOTHER_EDITION -> {
				byte[] archive = archiveWithDatabase("GeoIP2-City", recent.getEpochSecond());
				yield new FakeArchiveSource(archive, sha256(archive));
			}
			case DATABASE_TOO_OLD -> {
				byte[] archive = archiveWithDatabase(CountryDatabase.EDITION,
					Instant.parse("2026-06-01T00:00:00Z").getEpochSecond());
				yield new FakeArchiveSource(archive, sha256(archive));
			}
		};
	}

	private GeoDatabaseStartup startup(GeoArchiveSource source, CountryDatabase database, boolean withKey) {
		GeoProperties properties = new GeoProperties(true, directory, withKey ? "1" : null, withKey ? "key" : null);
		GeoDatabaseUpdater updater = new GeoDatabaseUpdater(properties, source, database, NOW);
		return new GeoDatabaseStartup(database, updater);
	}

	@Test
	void startupDownloadsWhenTheDatabaseIsMissing() throws Exception {
		byte[] archive = archiveWithDatabase(CountryDatabase.EDITION, Instant.parse("2026-12-10T00:00:00Z").getEpochSecond());
		FakeArchiveSource source = new FakeArchiveSource(archive, sha256(archive));
		CountryDatabase database = database();

		startup(source, database, true).refreshIfUnavailable();

		assertThat(source.checksumChecks.get()).isEqualTo(1);
		assertThat(source.downloads.get()).isEqualTo(1);
		assertThat(database.availability()).isEqualTo(GeoAvailability.AVAILABLE);
	}

	@Test
	void startupDownloadsWhenTheDatabaseIsExpired() throws Exception {
		CountryDatabase database = database();
		SyntheticCountryDatabase.write(database.file(), CountryDatabase.EDITION,
			Instant.parse("2026-06-01T00:00:00Z").getEpochSecond(),
			List.of(new Network("8.8.8.0/24", "US")));
		database.reload();
		byte[] archive = archiveWithDatabase(CountryDatabase.EDITION, Instant.parse("2026-12-10T00:00:00Z").getEpochSecond());
		FakeArchiveSource source = new FakeArchiveSource(archive, sha256(archive));

		startup(source, database, true).refreshIfUnavailable();

		assertThat(source.downloads.get()).isEqualTo(1);
		assertThat(database.availability()).isEqualTo(GeoAvailability.AVAILABLE);
	}

	@Test
	void startupLeavesACurrentDatabaseAlone() throws Exception {
		byte[] archive = archiveWithDatabase(CountryDatabase.EDITION, Instant.parse("2026-12-10T00:00:00Z").getEpochSecond());
		FakeArchiveSource source = new FakeArchiveSource(archive, sha256(archive));
		CountryDatabase database = database();
		updater(source, database, true).refresh();
		source.checksumChecks.set(0);
		source.downloads.set(0);

		startup(source, database, true).refreshIfUnavailable();

		assertThat(source.checksumChecks.get()).isZero();
		assertThat(source.downloads.get()).isZero();
	}

	@Test
	void startupSkipsWhenTheLicenseKeyIsMissing() throws Exception {
		byte[] archive = archiveWithDatabase(CountryDatabase.EDITION, Instant.parse("2026-12-10T00:00:00Z").getEpochSecond());
		FakeArchiveSource source = new FakeArchiveSource(archive, sha256(archive));
		CountryDatabase database = new CountryDatabase(new GeoProperties(true, directory, null, null), NOW);

		startup(source, database, false).refreshIfUnavailable();

		assertThat(source.checksumChecks.get()).isZero();
		assertThat(source.downloads.get()).isZero();
		assertThat(database.availability()).isEqualTo(GeoAvailability.LICENSE_KEY_MISSING);
	}

	@Test
	void downloadsVerifiesAndInstallsTheDatabase() throws Exception {
		byte[] archive = archiveWithDatabase(CountryDatabase.EDITION, Instant.parse("2026-12-10T00:00:00Z").getEpochSecond());
		FakeArchiveSource source = new FakeArchiveSource(archive, sha256(archive));
		CountryDatabase database = database();

		updater(source, database, true).refresh();

		assertThat(database.file()).exists();
		assertThat(database.availability()).isEqualTo(GeoAvailability.AVAILABLE);
		assertThat(database.lastError()).isEmpty();
		assertThat(database.countryOf(InetAddress.getByName("8.8.8.8"))).contains("US");
	}

	@Test
	void skipsTheDownloadWhenTheChecksumIsUnchanged() throws Exception {
		byte[] archive = archiveWithDatabase(CountryDatabase.EDITION, Instant.parse("2026-12-10T00:00:00Z").getEpochSecond());
		FakeArchiveSource source = new FakeArchiveSource(archive, sha256(archive));
		CountryDatabase database = database();
		GeoDatabaseUpdater updater = updater(source, database, true);

		updater.refresh();
		updater.refresh();

		assertThat(source.downloads.get()).isEqualTo(1);
	}

	@ParameterizedTest
	@EnumSource(BadDownload.class)
	void aBadDownloadNeverReplacesTheDatabaseAndRecordsTheError(BadDownload kind) throws Exception {
		CountryDatabase database = database();

		updater(badSource(kind), database, true).refresh();

		assertThat(database.file()).doesNotExist();
		assertThat(database.lastError()).isPresent();
	}
}
