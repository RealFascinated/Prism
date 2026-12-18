package cc.fascinated.prism.platform.monitoring.geo;

import cc.fascinated.prism.common.geo.CountryDatabase;
import cc.fascinated.prism.common.geo.GeoAvailability;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Fetches the country database in the background right after startup when it is missing, expired or the license key is absent, so a fresh
 * instance does not wait for the daily scheduled check and the skip is logged. A usable database makes no startup
 * request; the daily check still notices a newer published checksum and retries a failed startup attempt.
 */
@Component
public class GeoDatabaseStartup implements ApplicationRunner {

	private final CountryDatabase database;
	private final GeoDatabaseUpdater updater;

	public GeoDatabaseStartup(CountryDatabase database, GeoDatabaseUpdater updater) {
		this.database = database;
		this.updater = updater;
	}

	@Override
	public void run(ApplicationArguments arguments) {
		Thread.startVirtualThread(this::refreshIfUnavailable);
	}

	/**
	 * Runs a refresh unless the database is currently usable, so a restart with a valid file makes no request.
	 */
	void refreshIfUnavailable() {
		GeoAvailability availability = database.availability();
		if (availability == GeoAvailability.NOT_DOWNLOADED || availability == GeoAvailability.EXPIRED
			|| availability == GeoAvailability.LICENSE_KEY_MISSING) {
			updater.refresh();
		}
	}
}
