package cc.fascinated.prism.analytics.pack.service;

import cc.fascinated.prism.analytics.actor.model.ActorRules;
import cc.fascinated.prism.analytics.pack.model.PackManifest;
import cc.fascinated.prism.analytics.pack.model.ProjectPack;
import cc.fascinated.prism.common.exception.ApiException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.HttpStatus;

/**
 * The project types the server offers, loaded once at startup from {@code projecttypes/<type>/} on the classpath. The
 * data is immutable: a type is only ever changed by a new release, never at runtime.
 */
public class PackRegistry {

	/** The type given to a project created without one. */
	public static final String DEFAULT_TYPE = "generic";

	private static final String TYPES_LOCATION = "classpath*:projecttypes/*/pack.json";
	private static final Pattern TYPE_FROM_LOCATION = Pattern.compile("projecttypes/([^/]+)/pack\\.json$");

	private final Map<String, ProjectPack> packsByType = new LinkedHashMap<>();
	private final Set<String> sessionTopologyIds;
	private final Set<String> managedKeyRegistryIds;

	/**
	 * Loads and validates every listed type.
	 *
	 * @param objectMapper reads the JSON files, rejecting unknown fields
	 * @param types the type slugs to load, each a folder under {@code projecttypes/}
	 * @param sessionTopologyIds the topology ids a pack may declare
	 * @param managedKeyRegistryIds the registry ids a pack may name for a managed key
	 * @throws IllegalStateException when a pack cannot be read or breaks a validation rule
	 */
	public PackRegistry(ObjectMapper objectMapper, List<String> types, Set<String> sessionTopologyIds,
		Set<String> managedKeyRegistryIds) {
		this.sessionTopologyIds = Set.copyOf(sessionTopologyIds);
		this.managedKeyRegistryIds = Set.copyOf(managedKeyRegistryIds);
		ObjectMapper strictMapper = objectMapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
			.build();
		for (String type : types) {
			if (packsByType.containsKey(type)) {
				throw new IllegalStateException("Project type " + type + " is listed twice");
			}
			packsByType.put(type, load(strictMapper, type));
		}
	}

	/**
	 * Finds the project types shipped on the classpath by their {@code pack.json} folders, so adding a folder adds a
	 * type with no code change.
	 *
	 * @return the type slugs in alphabetical order
	 * @throws IllegalStateException when the classpath cannot be scanned
	 */
	public static List<String> builtInTypes() {
		Resource[] packFiles;
		try {
			packFiles = new PathMatchingResourcePatternResolver().getResources(TYPES_LOCATION);
		} catch (IOException exception) {
			throw new IllegalStateException("Cannot scan the built-in project types", exception);
		}
		return Arrays.stream(packFiles)
			.map(PackRegistry::typeOf)
			.sorted(Comparator.naturalOrder())
			.toList();
	}

	private static String typeOf(Resource packFile) {
		try {
			Matcher matcher = TYPE_FROM_LOCATION.matcher(packFile.getURL().toString());
			if (!matcher.find()) {
				throw new IllegalStateException("Cannot read the project type of " + packFile);
			}
			return matcher.group(1);
		} catch (IOException exception) {
			throw new IllegalStateException("Cannot read the project type of " + packFile, exception);
		}
	}

	/**
	 * Returns a project type, rejecting every unknown type rather than falling back to a default.
	 *
	 * @param type the type slug from a request or a stored project
	 * @return the pack of that type
	 * @throws ApiException 400 {@code invalid_project_type} when no pack has that type
	 */
	public ProjectPack require(String type) {
		ProjectPack pack = type == null ? null : packsByType.get(type);
		if (pack == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_project_type",
				"Choose a project type from the list");
		}
		return pack;
	}

	/**
	 * Lists every loaded project type in the order they were loaded.
	 *
	 * @return the packs, never empty
	 */
	public List<ProjectPack> list() {
		return List.copyOf(packsByType.values());
	}

	private ProjectPack load(ObjectMapper objectMapper, String type) {
		PackManifest manifest = read(objectMapper, "projecttypes/" + type + "/pack.json", PackManifest.class);
		if (!type.equals(manifest.type())) {
			throw new IllegalStateException("Project type folder " + type + " declares " + manifest.type());
		}
		Map<String, ActorRules> presets = new LinkedHashMap<>();
		for (String presetId : manifest.presets()) {
			presets.put(presetId, read(objectMapper, "projecttypes/" + type + "/presets/" + presetId + ".json",
				ActorRules.class));
		}
		try {
			ProjectPack pack = new ProjectPack(manifest.type(), manifest.label(), manifest.pageIds(), manifest.pages(),
				presets, manifest.layerNames(), manifest.events(), manifest.metrics(),
				EventPropertySchemas.compile(manifest.events()), manifest.sessionTopology(), manifest.managedKeys(),
				manifest.defaultPresets());
			PackValidator.validate(pack, sessionTopologyIds, managedKeyRegistryIds);
			return pack;
		} catch (IllegalArgumentException exception) {
			throw new IllegalStateException("Project type " + type + " is invalid: " + exception.getMessage(),
				exception);
		}
	}

	private static <T> T read(ObjectMapper objectMapper, String path, Class<T> type) {
		ClassPathResource resource = new ClassPathResource(path);
		if (!resource.exists()) {
			throw new IllegalStateException("Missing project pack file " + path);
		}
		try (InputStream input = resource.getInputStream()) {
			return objectMapper.readValue(input, type);
		} catch (IOException exception) {
			throw new IllegalStateException("Cannot read project pack file " + path, exception);
		}
	}
}
