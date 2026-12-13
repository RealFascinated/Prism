package cc.fascinated.prism.analytics.dashboard.layout;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The default and minimum grid size of every data panel type, read once from {@code dashboard/layout-sizes.json}. The
 * frontend keeps a copy of that file and a test fails when the two differ, so both sides always size panels alike.
 */
public final class LayoutSizes {

	/** Width of the dashboard grid; a panel's {@code x + w} can be at most this. */
	public static final int GRID_COLUMNS = 24;

	private static final String RESOURCE = "dashboard/layout-sizes.json";
	private static final Map<String, PanelSizes> BY_TYPE = load();

	/**
	 * A width and height in grid units.
	 */
	public record Size(int w, int h) {
	}

	/**
	 * The size a new panel of a type starts with and the smallest size it can be given.
	 */
	public record PanelSizes(Size defaultSize, Size minSize) {
	}

	/**
	 * Looks up the sizes of a data panel type.
	 *
	 * @param type the panel type name, as the definition schema spells it
	 * @return the sizes, or empty for a type that is not a data panel (such as {@code row})
	 */
	public static Optional<PanelSizes> of(String type) {
		return Optional.ofNullable(BY_TYPE.get(type));
	}

	private static Map<String, PanelSizes> load() {
		try (InputStream stream = new ClassPathResource(RESOURCE).getInputStream()) {
			JsonNode document = JsonMapper.builder().build().readTree(stream);
			Map<String, PanelSizes> sizes = new LinkedHashMap<>();
			document.properties().forEach((entry) -> sizes.put(entry.getKey(),
				new PanelSizes(size(entry.getValue().path("default")), size(entry.getValue().path("min")))));
			return Map.copyOf(sizes);
		} catch (IOException exception) {
			throw new UncheckedIOException("Cannot read " + RESOURCE, exception);
		}
	}

	private static Size size(JsonNode node) {
		return new Size(node.path("w").asInt(), node.path("h").asInt());
	}
}
