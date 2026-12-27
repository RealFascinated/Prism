package cc.fascinated.prism.common.geo;

import cc.fascinated.prism.common.web.ip.IpLiterals;
import java.net.InetAddress;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Resolves the country of an address through the one country database. It is the single entry point for both producers:
 * the transient address of an entry event and the browser address of a web page view. Private, reserved and loopback
 * addresses never reach the database.
 */
@Component
public class CountryLookup {

	private final GeoProperties properties;
	private final CountryDatabase database;

	public CountryLookup(GeoProperties properties, CountryDatabase database) {
		this.properties = properties;
		this.database = database;
	}

	/**
	 * Resolves the country of an address.
	 *
	 * @param address an IPv4 or IPv6 literal; anything else resolves to nothing
	 * @return the uppercase ISO 3166-1 alpha-2 code, or empty when geography is off, the address is not public or the
	 *         database has no answer
	 */
	public Optional<String> lookup(String address) {
		if (!properties.enabled()) {
			return Optional.empty();
		}
		return IpLiterals.parseAddress(address)
			.filter(CountryLookup::isPublic)
			.flatMap(database::countryOf);
	}

	/**
	 * Refuses the address ranges that no public database maps to a country.
	 *
	 * @param address a parsed address
	 * @return {@code true} when the address is routable on the public internet
	 */
	static boolean isPublic(InetAddress address) {
		if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
			|| address.isSiteLocalAddress() || address.isMulticastAddress()) {
			return false;
		}
		byte[] bytes = address.getAddress();
		if (bytes.length == 4) {
			int first = bytes[0] & 0xFF;
			int second = bytes[1] & 0xFF;
			boolean carrierGrade = first == 100 && (second & 0xC0) == 64;
			boolean reserved = first >= 240;
			return !carrierGrade && !reserved;
		}
		boolean uniqueLocal = (bytes[0] & 0xFE) == 0xFC;
		return !uniqueLocal;
	}
}
