package cc.fascinated.prism.platform.monitoring.geo;

import cc.fascinated.prism.common.geo.CountryDatabase;
import cc.fascinated.prism.common.geo.GeoProperties;
import com.maxmind.geoip2.DatabaseReader;
import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Refreshes the country database from the publisher. A refresh checks the published checksum first and downloads only when
 * it differs from the one the shared directory already holds. Downloads are bounded in bytes and time, verified against the
 * checksum, validated as a current GeoLite2-Country database and then swapped in with an atomic rename, so a failed refresh
 * never touches the database that is in use.
 */
@Component
public class GeoDatabaseUpdater {

	/** Largest compressed archive accepted; the country edition is about 10 MB. */
	static final long MAX_ARCHIVE_BYTES = 64L * 1024 * 1024;
	/** Largest expanded database accepted. */
	static final long MAX_DATABASE_BYTES = 128L * 1024 * 1024;
	/** Longest time one download may take, checked while the body streams. */
	static final Duration MAX_DOWNLOAD_TIME = Duration.ofMinutes(10);

	private static final String CHECKSUM_FILE = "country.sha256";
	private static final String LOCK_FILE = "geo.lock";
	private static final String DOWNLOAD_FILE = "country.download";
	private static final String EXTRACTED_FILE = "country.extracted";
	private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
	private static final String DATABASE_ENTRY_NAME = CountryDatabase.EDITION + ".mmdb";
	private static final Logger LOGGER = LoggerFactory.getLogger(GeoDatabaseUpdater.class);

	private final GeoProperties properties;
	private final GeoArchiveSource source;
	private final CountryDatabase database;
	private final Clock clock;

	public GeoDatabaseUpdater(GeoProperties properties, GeoArchiveSource source, CountryDatabase database, Clock clock) {
		this.properties = properties;
		this.source = source;
		this.database = database;
		this.clock = clock;
	}

	/**
	 * Runs one refresh. It does nothing when geography is off or no license key is set. When another instance holds the
	 * shared lock, this run is skipped. The outcome is recorded on the database for the admin status; no exception escapes.
	 */
	public void refresh() {
		if (!properties.enabled()) {
			return;
		}
		if (!properties.hasLicenseKey()) {
			LOGGER.info("Geography database refresh skipped: no license key is set");
			return;
		}
		try {
			Files.createDirectories(properties.directory());
			try (FileChannel channel = FileChannel.open(properties.directory().resolve(LOCK_FILE),
				StandardOpenOption.CREATE, StandardOpenOption.WRITE);
				 FileLock lock = channel.tryLock()) {
				if (lock == null) {
					LOGGER.info("Geography database refresh skipped: another instance is refreshing it");
					return;
				}
				refreshLocked();
			} catch (OverlappingFileLockException sameJvm) {
				LOGGER.info("Geography database refresh skipped: another instance is refreshing it");
				return;
			}
			database.recordRefreshOutcome(null);
		} catch (GeoRefreshException failure) {
			LOGGER.warn("Geography database refresh failed: {}", failure.getMessage());
			database.recordRefreshOutcome(failure.getMessage());
		} catch (IOException exception) {
			String message = "The geography directory cannot be written";
			LOGGER.warn("Geography database refresh failed: {}", message);
			database.recordRefreshOutcome(message);
		}
	}

	private void refreshLocked() throws IOException {
		String expected = publishedChecksum();
		if (expected.equals(storedChecksum()) && Files.exists(database.file())) {
			LOGGER.info("Geography database is already current");
			return;
		}
		Path directory = properties.directory();
		Path download = directory.resolve(DOWNLOAD_FILE);
		Path extracted = directory.resolve(EXTRACTED_FILE);
		try {
			download(download, expected);
			extractDatabase(download, extracted);
			Instant buildDate = validate(extracted);
			Files.move(extracted, database.file(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			writeChecksum(expected);
			database.reload();
			LOGGER.info("Geography database downloaded: {} build {}", CountryDatabase.EDITION, buildDate);
		} finally {
			Files.deleteIfExists(download);
			Files.deleteIfExists(extracted);
		}
	}

	private String publishedChecksum() throws IOException {
		String text = source.fetchChecksum();
		String digest = text.strip().split("\\s+")[0].toLowerCase(Locale.ROOT);
		if (!SHA256.matcher(digest).matches()) {
			throw new GeoRefreshException("MaxMind sent a checksum that is not a SHA-256 digest");
		}
		return digest;
	}

	private String storedChecksum() throws IOException {
		Path file = properties.directory().resolve(CHECKSUM_FILE);
		return Files.exists(file) ? Files.readString(file).strip() : "";
	}

	private void writeChecksum(String checksum) throws IOException {
		Path temporary = properties.directory().resolve(CHECKSUM_FILE + ".tmp");
		Files.writeString(temporary, checksum);
		Files.move(temporary, properties.directory().resolve(CHECKSUM_FILE), StandardCopyOption.ATOMIC_MOVE,
			StandardCopyOption.REPLACE_EXISTING);
	}

	/**
	 * Streams the archive to a file, bounded in bytes and time, and checks its SHA-256 against the published value.
	 */
	private void download(Path target, String expectedChecksum) throws IOException {
		MessageDigest digest = sha256();
		Instant deadline = clock.instant().plus(MAX_DOWNLOAD_TIME);
		try (InputStream body = source.openArchive();
			 OutputStream output = Files.newOutputStream(target);
			 InputStream digesting = new DigestInputStream(body, digest)) {
			copyBounded(digesting, output, MAX_ARCHIVE_BYTES, deadline, "The download is larger than the size limit");
		} catch (GeoRefreshException refresh) {
			throw refresh;
		} catch (IOException interrupted) {
			throw new GeoRefreshException("The download failed");
		}
		String actual = HexFormat.of().formatHex(digest.digest());
		if (!actual.equals(expectedChecksum)) {
			throw new GeoRefreshException("The download does not match its published checksum");
		}
	}

	/**
	 * Extracts the country database from the gzip-compressed tar, bounded in bytes.
	 */
	private void extractDatabase(Path archive, Path target) throws IOException {
		try (InputStream file = new BufferedInputStream(Files.newInputStream(archive));
			 TarArchiveInputStream tar = new TarArchiveInputStream(new GZIPInputStream(file))) {
			TarArchiveEntry entry;
			while ((entry = tar.getNextEntry()) != null) {
				if (entry.isFile() && entry.getName().endsWith("/" + DATABASE_ENTRY_NAME)) {
					try (OutputStream output = Files.newOutputStream(target)) {
						copyBounded(tar, output, MAX_DATABASE_BYTES, Instant.MAX,
							"The database is larger than the size limit");
					}
					return;
				}
			}
		} catch (EOFException | ZipException truncated) {
			throw new GeoRefreshException("The archive is truncated or corrupt");
		}
		throw new GeoRefreshException("The archive does not contain " + DATABASE_ENTRY_NAME);
	}

	/**
	 * Checks that the extracted file is a GeoLite2-Country database that is not older than the age limit.
	 *
	 * @param candidate the extracted file
	 * @return the database build date
	 */
	private Instant validate(Path candidate) throws IOException {
		try (DatabaseReader reader = new DatabaseReader.Builder(candidate.toFile()).build()) {
			if (!CountryDatabase.EDITION.equals(reader.metadata().databaseType())) {
				throw new GeoRefreshException("The archive is not a " + CountryDatabase.EDITION + " database");
			}
			Instant built = reader.metadata().buildTime();
			if (built.isBefore(clock.instant().minus(CountryDatabase.MAX_AGE))) {
				throw new GeoRefreshException("The published database is older than " + CountryDatabase.MAX_AGE.toDays()
					+ " days");
			}
			return built;
		} catch (GeoRefreshException refresh) {
			throw refresh;
		} catch (IOException | RuntimeException invalid) {
			throw new GeoRefreshException("The database file cannot be read");
		}
	}

	private void copyBounded(InputStream input, OutputStream output, long limit, Instant deadline,
		String limitMessage) throws IOException {
		byte[] buffer = new byte[64 * 1024];
		long total = 0;
		int read;
		while ((read = input.read(buffer)) != -1) {
			total += read;
			if (total > limit) {
				throw new GeoRefreshException(limitMessage);
			}
			if (clock.instant().isAfter(deadline)) {
				throw new GeoRefreshException("The download took longer than the time limit");
			}
			output.write(buffer, 0, read);
		}
	}

	private static MessageDigest sha256() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException impossible) {
			throw new IllegalStateException("Every Java runtime provides SHA-256", impossible);
		}
	}
}
