package cc.fascinated.prism.common.geo;

import static org.assertj.core.api.Assertions.assertThat;

import cc.fascinated.prism.support.SyntheticCountryDatabase;
import cc.fascinated.prism.support.SyntheticCountryDatabase.Network;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CountryLookupTests {

	private static final long BUILD_2026_12_10 = Instant.parse("2026-12-10T00:00:00Z").getEpochSecond();
	private static final Clock NOW = Clock.fixed(Instant.parse("2026-12-17T00:00:00Z"), ZoneOffset.UTC);

	@TempDir
	Path directory;

	private void writeDatabase(long buildEpochSeconds) throws Exception {
		SyntheticCountryDatabase.write(directory.resolve(CountryDatabase.FILE_NAME), CountryDatabase.EDITION,
			buildEpochSeconds, List.of(new Network("8.8.8.0/24", "us"), new Network("2a00:1450::/32", "de")));
	}

	private CountryLookup lookupFor(boolean enabled) {
		GeoProperties properties = new GeoProperties(enabled, directory, "1", "key");
		CountryDatabase database = new CountryDatabase(properties, NOW);
		database.reload();
		return new CountryLookup(properties, database);
	}

	@BeforeEach
	void writeCurrentDatabase() throws Exception {
		writeDatabase(BUILD_2026_12_10);
	}

	@Test
	void resolvesPublicIpv4AndUppercasesTheCode() {
		assertThat(lookupFor(true).lookup("8.8.8.8")).contains("US");
	}

	@Test
	void resolvesPublicIpv6() {
		assertThat(lookupFor(true).lookup("2a00:1450:4001::200e")).contains("DE");
	}

	@Test
	void returnsNothingWhenGeographyIsDisabled() {
		assertThat(lookupFor(false).lookup("8.8.8.8")).isEmpty();
	}

	@Test
	void returnsNothingForPrivateLoopbackAndReservedAddresses() {
		CountryLookup lookup = lookupFor(true);
		assertThat(lookup.lookup("10.1.2.3")).isEmpty();
		assertThat(lookup.lookup("192.168.0.1")).isEmpty();
		assertThat(lookup.lookup("127.0.0.1")).isEmpty();
		assertThat(lookup.lookup("100.64.0.1")).isEmpty();
		assertThat(lookup.lookup("240.0.0.1")).isEmpty();
		assertThat(lookup.lookup("fc00::1")).isEmpty();
		assertThat(lookup.lookup("::1")).isEmpty();
	}

	@Test
	void returnsNothingForTextThatIsNotAnAddress() {
		CountryLookup lookup = lookupFor(true);
		assertThat(lookup.lookup("example.com")).isEmpty();
		assertThat(lookup.lookup("8.8.8")).isEmpty();
	}

	@Test
	void returnsNothingWhenTheDatabaseIsExpired() throws Exception {
		writeDatabase(Instant.parse("2026-06-01T00:00:00Z").getEpochSecond());
		assertThat(lookupFor(true).lookup("8.8.8.8")).isEmpty();
	}

	@Test
	void returnsNothingWhenNoDatabaseExists() {
		GeoProperties properties = new GeoProperties(true, directory.resolve("missing"), "1", "key");
		CountryDatabase database = new CountryDatabase(properties, NOW);
		database.reload();
		assertThat(new CountryLookup(properties, database).lookup("8.8.8.8")).isEmpty();
	}
}
