package cc.fascinated.prism.common.geo;

import com.maxmind.geoip2.DatabaseReader;
import com.maxmind.geoip2.exception.GeoIp2Exception;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Holds the open country database and swaps it for a new file. Lookups share a read lock and a swap takes the write lock,
 * so a reader is closed only after every lookup that started on it has returned. Every instance loads the file from the
 * shared directory, so a refresh made by one instance reaches the others through {@link #reloadIfChanged()}.
 */
@Component
public class CountryDatabase {

	/** File name of the validated country database inside the geo directory. */
	public static final String FILE_NAME = "country.mmdb";
	/** The database type MaxMind writes into the metadata of the country edition. */
	public static final String EDITION = "GeoLite2-Country";
	/** A database whose build is older than this is treated as expired and its lookups are ignored. */
	public static final Duration MAX_AGE = Duration.ofDays(45);

	private static final Logger LOGGER = LoggerFactory.getLogger(CountryDatabase.class);

	private final GeoProperties properties;
	private final Clock clock;
	private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
	private DatabaseReader reader;
	private Instant buildDate;
	private FileStamp loadedStamp;
	private volatile Instant lastRefresh;
	private volatile String lastError;

	public CountryDatabase(GeoProperties properties, Clock clock) {
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Opens a database that an earlier run left in the geo directory, so lookups work before the first refresh.
	 */
	@PostConstruct
	void loadAtStartup() {
		reload();
	}

	/**
	 * The validated database file.
	 *
	 * @return the path of {@code country.mmdb} in the geo directory
	 */
	public Path file() {
		return properties.directory().resolve(FILE_NAME);
	}

	/**
	 * Opens the database file, replacing the open reader. A missing file, a file of another edition and a file that
	 * cannot be parsed all leave the database closed; the reason is logged without any address.
	 */
	public void reload() {
		lock.writeLock().lock();
		try {
			closeReader();
			Path path = file();
			FileStamp stamp = currentStamp();
			loadedStamp = stamp;
			if (stamp == null) {
				LOGGER.debug("No geography database yet in {}", properties.directory());
				return;
			}
			try {
				DatabaseReader opened = new DatabaseReader.Builder(path.toFile()).build();
				if (!EDITION.equals(opened.metadata().databaseType())) {
					opened.close();
					LOGGER.warn("Ignoring the geography file: it is not a {} database", EDITION);
					return;
				}
				reader = opened;
				buildDate = opened.metadata().buildTime();
				lastRefresh = stamp.modified();
			} catch (IOException exception) {
				LOGGER.warn("The geography database could not be opened: {}", exception.getClass().getSimpleName());
			}
		} finally {
			lock.writeLock().unlock();
		}
	}

	/**
	 * Reloads the file when another instance replaced it, or removed it, since this one loaded it.
	 */
	public void reloadIfChanged() {
		if (!Objects.equals(currentStamp(), loadedStamp)) {
			reload();
		}
	}

	/**
	 * Looks up the country of an address. The caller has already decided that the address may be looked up.
	 *
	 * @param address a parsed IP address
	 * @return the uppercase ISO 3166-1 alpha-2 code, or empty when the database is missing, expired or has no country
	 */
	public Optional<String> countryOf(InetAddress address) {
		lock.readLock().lock();
		try {
			if (reader == null || isExpired()) {
				return Optional.empty();
			}
			return reader.tryCountry(address)
				.map((response) -> response.country().isoCode())
				.filter((isoCode) -> isoCode != null && !isoCode.isEmpty())
				.map((isoCode) -> isoCode.toUpperCase(Locale.ROOT));
		} catch (IOException | GeoIp2Exception exception) {
			// The exception text can contain the address, so only its type is logged.
			LOGGER.debug("Country lookup failed: {}", exception.getClass().getSimpleName());
			return Optional.empty();
		} finally {
			lock.readLock().unlock();
		}
	}

	/**
	 * Works out what state the database is in.
	 *
	 * @return the availability for administrators
	 */
	public GeoAvailability availability() {
		if (!properties.enabled()) {
			return GeoAvailability.DISABLED;
		}
		if (!properties.hasLicenseKey()) {
			return GeoAvailability.LICENSE_KEY_MISSING;
		}
		lock.readLock().lock();
		try {
			if (reader == null) {
				return GeoAvailability.NOT_DOWNLOADED;
			}
			return isExpired() ? GeoAvailability.EXPIRED : GeoAvailability.AVAILABLE;
		} finally {
			lock.readLock().unlock();
		}
	}

	/**
	 * The build date of the open database.
	 *
	 * @return the build date, or empty when no database is open
	 */
	public Optional<Instant> buildDate() {
		lock.readLock().lock();
		try {
			return Optional.ofNullable(buildDate);
		} finally {
			lock.readLock().unlock();
		}
	}

	/**
	 * When the database was last refreshed on this instance.
	 *
	 * @return the time of the last successful load or refresh, or empty when there has been none
	 */
	public Optional<Instant> lastRefresh() {
		return Optional.ofNullable(lastRefresh);
	}

	/**
	 * The sanitized reason the last refresh failed.
	 *
	 * @return the message, or empty when the last refresh succeeded or none ran
	 */
	public Optional<String> lastError() {
		return Optional.ofNullable(lastError);
	}

	/**
	 * Records the outcome of a refresh so administrators can see it.
	 *
	 * @param message a fixed sentence without the URL, key or any response text, or {@code null} after a success
	 */
	public void recordRefreshOutcome(String message) {
		lastError = message;
		if (message == null) {
			lastRefresh = clock.instant();
		}
	}

	/**
	 * Identifies the file version on disk, so a replaced file is noticed even when its size is unchanged.
	 *
	 * @return the modification time and size, or {@code null} when there is no file or it cannot be read
	 */
	private FileStamp currentStamp() {
		Path path = file();
		try {
			return new FileStamp(Files.getLastModifiedTime(path).toInstant(), Files.size(path));
		} catch (NoSuchFileException missing) {
			return null;
		} catch (IOException exception) {
			LOGGER.warn("The geography database could not be checked: {}", exception.getClass().getSimpleName());
			return null;
		}
	}

	private boolean isExpired() {
		return buildDate == null || buildDate.isBefore(clock.instant().minus(MAX_AGE));
	}

	private void closeReader() {
		if (reader == null) {
			return;
		}
		try {
			reader.close();
		} catch (IOException exception) {
			LOGGER.debug("Closing the replaced geography database failed: {}", exception.getClass().getSimpleName());
		}
		reader = null;
		buildDate = null;
	}

	private record FileStamp(Instant modified, long size) {
	}
}
