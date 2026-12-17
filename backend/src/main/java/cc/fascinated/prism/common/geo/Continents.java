package cc.fascinated.prism.common.geo;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The continent of each ISO 3166-1 alpha-2 country, read from the versioned {@code geo/continents.json} resource. Every
 * territory appears under exactly one continent; the resource is checked when the class loads, so a broken mapping fails
 * at startup instead of grouping countries wrongly.
 */
public final class Continents {

	private static final String RESOURCE = "geo/continents.json";
	private static final Map<String, String> CONTINENT_BY_COUNTRY = load();

	/**
	 * Returns the continent code of a country.
	 *
	 * @param countryCode uppercase ISO 3166-1 alpha-2 code
	 * @return the two-letter continent code (AF, AN, AS, EU, NA, OC or SA), or empty when the country is not mapped
	 */
	public static Optional<String> continentOf(String countryCode) {
		return Optional.ofNullable(CONTINENT_BY_COUNTRY.get(countryCode));
	}

	private static Map<String, String> load() {
		JsonMapper mapper = JsonMapper.builder().build();
		try (InputStream stream = Continents.class.getClassLoader().getResourceAsStream(RESOURCE)) {
			if (stream == null) {
				throw new IllegalStateException("Missing " + RESOURCE);
			}
			JsonNode continents = mapper.readTree(stream).get("continents");
			Map<String, String> result = new HashMap<>();
			for (Map.Entry<String, JsonNode> continent : continents.properties()) {
				for (JsonNode country : continent.getValue()) {
					if (result.put(country.stringValue(), continent.getKey()) != null) {
						throw new IllegalStateException(country.stringValue() + " is mapped to two continents");
					}
				}
			}
			return Map.copyOf(result);
		} catch (IOException exception) {
			throw new IllegalStateException("Cannot read " + RESOURCE, exception);
		}
	}
}
