package cc.fascinated.prism.analytics.registry.service;

import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository;
import cc.fascinated.prism.tenancy.project.repository.ProjectRepository.RegistryRefreshTarget;
import cc.fascinated.prism.analytics.registry.config.RegistryProperties;
import cc.fascinated.prism.analytics.registry.dto.EventNameResponse;
import cc.fascinated.prism.analytics.registry.dto.PropertyResponse;
import cc.fascinated.prism.analytics.registry.repository.EventDefinitionRepository;
import cc.fascinated.prism.analytics.registry.repository.PropertyDefinitionRepository;
import cc.fascinated.prism.analytics.registry.service.RegistryScanner.ScannedEvent;
import cc.fascinated.prism.analytics.registry.service.RegistryScanner.ScannedProperty;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The registry of event names and property keys that powers autocomplete. A recurring background task fills it from
 * ClickHouse; nothing here runs on the ingest path. Reads come from Postgres and need only project VIEW.
 */
@Service
public class PropertyRegistryService {

	private static final Logger LOGGER = LoggerFactory.getLogger(PropertyRegistryService.class);

	private final AccessService accessService;
	private final ProjectRepository projectRepository;
	private final EventDefinitionRepository eventRepository;
	private final PropertyDefinitionRepository propertyRepository;
	private final RegistryScanner scanner;
	private final RegistryProperties properties;
	private final Clock clock;

	public PropertyRegistryService(AccessService accessService, ProjectRepository projectRepository,
		EventDefinitionRepository eventRepository, PropertyDefinitionRepository propertyRepository,
		RegistryScanner scanner, RegistryProperties properties, Clock clock) {
		this.accessService = accessService;
		this.projectRepository = projectRepository;
		this.eventRepository = eventRepository;
		this.propertyRepository = propertyRepository;
		this.scanner = scanner;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Refreshes the registry of every project that can still receive events. A failing project is logged and
	 * skipped, so one bad project cannot starve the rest; its next run retries from the same point.
	 */
	public void refreshAll() {
		for (RegistryRefreshTarget target : projectRepository.findRegistryRefreshTargets()) {
			try {
				refreshProject(target);
			} catch (RuntimeException exception) {
				LOGGER.error("Registry refresh failed for project {}", target.getId(), exception);
			}
		}
	}

	/**
	 * Refreshes one project's event names and property keys from the events it has received since its last completed
	 * refresh and advances the project's watermark after both scans finish.
	 *
	 * @param projectId the project; an absent project is ignored
	 */
	public void refreshProject(UUID projectId) {
		projectRepository.findRegistryRefreshTarget(projectId).ifPresent(this::refreshProject);
	}

	/**
	 * Uses the same interval for names and properties. Committed pages can be replayed after a failure because the
	 * checkpoint only moves once both scans complete and the writes merge sightings idempotently.
	 * @param target the project and its last completed scan
	 */
	private void refreshProject(RegistryRefreshTarget target) {
		UUID projectId = target.getId();
		Instant through = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		Instant completed = target.getCompletedThrough();
		Instant since = completed == null ? through.minus(properties.initialLookback()) : completed.minus(properties.overlap());
		scanner.scanProperties(projectId, since, through, (page) -> upsertProperties(projectId, page));
		scanner.scanEventNames(projectId, since, through, (page) -> upsertEvents(projectId, page));
		projectRepository.advanceRegistryWatermark(projectId, through);
	}

	private void upsertEvents(UUID projectId, List<ScannedEvent> events) {
		eventRepository.upsertAll(projectId, events.stream().map(ScannedEvent::eventName).toArray(String[]::new),
			events.stream().map(ScannedEvent::firstSeen).toArray(Instant[]::new),
			events.stream().map(ScannedEvent::lastSeen).toArray(Instant[]::new));
	}

	private void upsertProperties(UUID projectId, List<ScannedProperty> page) {
		if (page.isEmpty()) {
			return;
		}
		propertyRepository.upsertAll(projectId, page.stream().map(ScannedProperty::eventName).toArray(String[]::new),
			page.stream().map(ScannedProperty::key).toArray(String[]::new),
			page.stream().map((property) -> String.join(",", observedTypes(property.types()))).toArray(String[]::new),
			page.stream().map(ScannedProperty::firstSeen).toArray(Instant[]::new),
			page.stream().map(ScannedProperty::lastSeen).toArray(Instant[]::new));
	}

	/**
	 * Lists a project's property keys.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param eventName only keys of this event; {@code null} for all events
	 * @param limit most keys to return, or {@code null} for the default
	 * @return the keys ordered by event name, then key
	 * @throws ApiException 404 or 403 from the access check, 400 {@code invalid_query} for a bad limit
	 */
	public List<PropertyResponse> listProperties(UUID userId, UUID projectId, String eventName, Integer limit) {
		UUID authorisedProjectId = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW)
			.project().getId();
		return propertyRepository.findOfProject(authorisedProjectId, eventName == null ? "" : eventName,
			PageRequest.of(0, resolveLimit(limit)));
	}

	/**
	 * Lists a project's event names.
	 *
	 * @param userId the acting user
	 * @param projectId the project
	 * @param prefix only names starting with this text, ignoring case; {@code null} for all
	 * @param limit most names to return, or {@code null} for the default
	 * @return the names in alphabetical order
	 * @throws ApiException 404 or 403 from the access check, 400 {@code invalid_query} for a bad prefix or limit
	 */
	public List<EventNameResponse> listEventNames(UUID userId, UUID projectId, String prefix, Integer limit) {
		UUID authorisedProjectId = accessService.requireProjectPermission(userId, projectId, ProjectPermission.VIEW)
			.project().getId();
		if (prefix != null && prefix.length() > properties.maxPrefixLength()) {
			throw invalid("prefix can be at most " + properties.maxPrefixLength() + " characters");
		}
		return eventRepository.findByPrefix(authorisedProjectId, prefix == null ? "" : prefix,
			PageRequest.of(0, resolveLimit(limit)));
	}

	private int resolveLimit(Integer limit) {
		if (limit == null) {
			return properties.defaultLimit();
		}
		if (limit < 1 || limit > properties.maxLimit()) {
			throw invalid("limit must be between 1 and " + properties.maxLimit());
		}
		return limit;
	}

	/**
	 * Maps ClickHouse type names to the few names the API shows.
	 *
	 * @param clickHouseTypes the types a path was stored as
	 * @return the distinct API type names in alphabetical order
	 */
	static List<String> observedTypes(List<String> clickHouseTypes) {
		TreeSet<String> names = new TreeSet<>();
		for (String type : clickHouseTypes) {
			names.add(observedType(type));
		}
		return List.copyOf(names);
	}

	private static String observedType(String clickHouseType) {
		if (clickHouseType.equals("String")) {
			return "string";
		}
		if (clickHouseType.equals("Bool")) {
			return "boolean";
		}
		if (clickHouseType.startsWith("Int") || clickHouseType.startsWith("UInt") || clickHouseType.startsWith("Float")
			|| clickHouseType.startsWith("Decimal")) {
			return "number";
		}
		if (clickHouseType.startsWith("Array")) {
			return "array";
		}
		return clickHouseType.toLowerCase(Locale.ROOT);
	}

	private static ApiException invalid(String message) {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_query", message);
	}
}
