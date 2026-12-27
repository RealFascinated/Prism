package cc.fascinated.prism.platform.mcp.write;

import cc.fascinated.prism.analytics.dashboard.builtin.BuiltinDashboards;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardResponse;
import cc.fascinated.prism.analytics.dashboard.dto.DashboardRevisionResponse;
import cc.fascinated.prism.analytics.dashboard.edit.DashboardEditException;
import cc.fascinated.prism.analytics.dashboard.edit.DashboardEditor;
import cc.fascinated.prism.analytics.dashboard.layout.DashboardPanels;
import cc.fascinated.prism.analytics.dashboard.service.DashboardRevisionService;
import cc.fascinated.prism.analytics.dashboard.service.DashboardService;
import cc.fascinated.prism.analytics.dashboard.service.WriteOrigin;
import cc.fascinated.prism.analytics.dashboard.validation.DashboardDefinitionValidator;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.identity.access.service.AccessService;
import cc.fascinated.prism.identity.access.service.ProjectAccess;
import cc.fascinated.prism.identity.access.service.ProjectPermission;
import cc.fascinated.prism.platform.mcp.dto.dashboard.McpPanelPreview;
import cc.fascinated.prism.platform.mcp.dto.McpProblemDetail;
import cc.fascinated.prism.platform.mcp.dto.dashboard.McpWriteResult;
import cc.fascinated.prism.platform.mcp.guide.GuideTopic;
import cc.fascinated.prism.platform.mcp.preview.PanelPreviewer;
import cc.fascinated.prism.platform.mcp.support.DashboardOutlines;
import cc.fascinated.prism.platform.mcp.support.McpArguments;
import cc.fascinated.prism.platform.mcp.auth.McpCall;
import cc.fascinated.prism.platform.mcp.support.McpProblems;
import cc.fascinated.prism.platform.mcp.support.McpToolError;
import cc.fascinated.prism.tenancy.org.repository.OrgRepository;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The write side of the MCP tools. Every write goes through {@link DashboardService} and
 * {@link DashboardRevisionService}, so access rules, validation, versioning, revisions and audit are the ones the app
 * uses; this class adds what a model needs on top: a dry run that returns exactly what would be saved, the whole batch
 * of an edit validated once, every problem reported at once and a result that says what the dashboard looks like now.
 * Every write needs an editor or admin role in an active project, also as a dry run.
 */
@Component
public class McpDashboardWriter {

	private static final Logger LOGGER = LoggerFactory.getLogger(McpDashboardWriter.class);
	static final int MAX_CHECKED_PANELS = 10;
	private static final String OPERATION_HINT = "Operations run in order and the batch stops at the first one that "
		+ "fails. " + McpProblems.hint(GuideTopic.WORKFLOW);

	private final AccessService accessService;
	private final DashboardService dashboardService;
	private final DashboardRevisionService revisionService;
	private final DashboardDefinitionValidator validator;
	private final BuiltinDashboards builtinDashboards;
	private final PanelPreviewer previewer;
	private final OrgRepository orgRepository;
	private final JsonMapper jsonMapper;
	private final Clock clock;

	public McpDashboardWriter(AccessService accessService, DashboardService dashboardService,
		DashboardRevisionService revisionService, DashboardDefinitionValidator validator,
		BuiltinDashboards builtinDashboards, PanelPreviewer previewer, OrgRepository orgRepository,
		JsonMapper jsonMapper, Clock clock) {
		this.accessService = accessService;
		this.dashboardService = dashboardService;
		this.revisionService = revisionService;
		this.validator = validator;
		this.builtinDashboards = builtinDashboards;
		this.previewer = previewer;
		this.orgRepository = orgRepository;
		this.jsonMapper = jsonMapper;
		this.clock = clock;
	}

	/**
	 * Creates a dashboard.
	 *
	 * @param call the caller and project
	 * @param name the new name
	 * @param definition the definition, or {@code null} for the starter dashboard
	 * @param dryRun whether to only report what would be saved
	 * @return the result
	 */
	public McpWriteResult create(McpCall call, String name, Map<String, Object> definition, boolean dryRun) {
		ProjectAccess access = authorise(call);
		JsonNode document = definition == null ? builtinDashboards.starter() : jsonMapper.valueToTree(definition);
		return createFrom(call, access, name, document, dryRun);
	}

	/**
	 * Applies a batch of edit operations as one save.
	 *
	 * @param call the caller and project
	 * @param dashboard the dashboard id
	 * @param operations the operations, see {@link DashboardEditor}
	 * @param expectedVersion the version the caller read, or {@code null} to edit the current one
	 * @param dryRun whether to only report what would be saved
	 * @return the result
	 */
	public McpWriteResult edit(McpCall call, String dashboard, List<Map<String, Object>> operations,
		Integer expectedVersion, boolean dryRun) {
		ProjectAccess access = authorise(call);
		DashboardResponse current = current(call, dashboard, expectedVersion);
		List<JsonNode> operationNodes = new ArrayList<>();
		if (operations != null) {
			for (Map<String, Object> operation : operations) {
				operationNodes.add(jsonMapper.valueToTree(operation));
			}
		}
		DashboardEditor.Edited edited;
		try {
			edited = DashboardEditor.apply(current.name(), current.definition(), operationNodes);
		} catch (DashboardEditException invalid) {
			throw McpToolError.invalid(List.of(new McpProblemDetail("operations[" + invalid.index() + "]",
				invalid.getMessage(), OPERATION_HINT)));
		}
		return save(call, access, current, edited.name(), edited.definition(), edited.touchedPanelIds(), dryRun);
	}

	/**
	 * Replaces a dashboard's definition.
	 *
	 * @param call the caller and project
	 * @param dashboard the dashboard id
	 * @param definition the new definition
	 * @param expectedVersion the version the caller read
	 * @param dryRun whether to only report what would be saved
	 * @return the result
	 */
	public McpWriteResult update(McpCall call, String dashboard, Map<String, Object> definition,
		Integer expectedVersion, boolean dryRun) {
		if (expectedVersion == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_argument",
				"expectedVersion is required: the version from get_dashboard");
		}
		ProjectAccess access = authorise(call);
		DashboardResponse current = current(call, dashboard, expectedVersion);
		return save(call, access, current, current.name(), jsonMapper.valueToTree(definition), null, dryRun);
	}

	/**
	 * Makes a dashboard equal to an old revision, as a new revision.
	 *
	 * @param call the caller and project
	 * @param dashboard the dashboard id
	 * @param revision the revision number to restore
	 * @param dryRun whether to only report what would be saved
	 * @return the result
	 */
	public McpWriteResult restore(McpCall call, String dashboard, int revision, boolean dryRun) {
		ProjectAccess access = authorise(call);
		DashboardResponse current = current(call, dashboard, null);
		if (!dryRun) {
			DashboardResponse restored = revisionService.restore(call.userId(), call.projectId(), current.id(),
				revision, origin(call));
			return result(call, access, restored, revisionService.latestNumber(current.id()), false, null);
		}
		DashboardRevisionResponse old = revisionService.get(call.userId(), call.projectId(), current.id(), revision);
		JsonNode canonical = requireValid(call, old.definition());
		requireNameFree(call, old.name(), current.id());
		DashboardResponse preview = new DashboardResponse(current.id(), old.name(), canonical,
			current.version() + 1, current.starred(), current.createdAt(), clock.instant());
		return result(call, access, preview, revisionService.latestNumber(current.id()) + 1, true, null);
	}

	/**
	 * Copies a dashboard under a new name.
	 *
	 * @param call the caller and project
	 * @param dashboard the dashboard to copy
	 * @param name the name of the copy
	 * @param dryRun whether to only report what would be saved
	 * @return the result
	 */
	public McpWriteResult duplicate(McpCall call, String dashboard, String name, boolean dryRun) {
		ProjectAccess access = authorise(call);
		DashboardResponse source = current(call, dashboard, null);
		return createFrom(call, access, name, source.definition(), dryRun);
	}

	private McpWriteResult createFrom(McpCall call, ProjectAccess access, String name, JsonNode definition,
		boolean dryRun) {
		String strippedName = requireName(name);
		JsonNode canonical = requireValid(call, definition);
		if (dryRun) {
			requireNameFree(call, strippedName, null);
			DashboardResponse preview = new DashboardResponse(null, strippedName, canonical, 1, false,
				clock.instant(), clock.instant());
			return result(call, access, preview, 1, true, null);
		}
		DashboardResponse created = dashboardService.create(call.userId(), call.projectId(), strippedName, definition,
			origin(call));
		return result(call, access, created, revisionService.latestNumber(created.id()), false, null);
	}

	private McpWriteResult save(McpCall call, ProjectAccess access, DashboardResponse current, String name,
		JsonNode definition, Set<String> touchedPanelIds, boolean dryRun) {
		String strippedName = requireName(name);
		JsonNode canonical = requireValid(call, definition);
		if (dryRun) {
			if (!strippedName.equals(current.name())) {
				requireNameFree(call, strippedName, current.id());
			}
			boolean changed = !strippedName.equals(current.name()) || !canonical.equals(current.definition());
			DashboardResponse preview = new DashboardResponse(current.id(), strippedName, canonical,
				current.version() + 1, current.starred(), current.createdAt(), clock.instant());
			return result(call, access, preview, revisionService.latestNumber(current.id()) + (changed ? 1 : 0),
				true, touchedPanelIds);
		}
		DashboardResponse saved = dashboardService.update(call.userId(), call.projectId(), current.id(),
			strippedName, definition, current.version(), origin(call));
		return result(call, access, saved, revisionService.latestNumber(current.id()), false, touchedPanelIds);
	}

	private McpWriteResult result(McpCall call, ProjectAccess access, DashboardResponse dashboard, int revision,
		boolean dryRun, Collection<String> panelIds) {
		return new McpWriteResult(dryRun, dashboard.version(), revision, path(access, dashboard.id()),
			DashboardOutlines.outline(dashboard, dryRun),
			warnings(call, dashboard.definition(), panelIds));
	}

	private ProjectAccess authorise(McpCall call) {
		return accessService.requireActiveProjectPermission(call.userId(), call.projectId(),
			ProjectPermission.EDIT_DEFINITIONS);
	}

	private DashboardResponse current(McpCall call, String dashboard, Integer expectedVersion) {
		DashboardResponse current = dashboardService.get(call.userId(), call.projectId(),
			McpArguments.uuid(dashboard, "dashboard"));
		if (expectedVersion != null && expectedVersion != current.version()) {
			throw McpToolError.versionConflict(expectedVersion, current.version());
		}
		return current;
	}

	/**
	 * Reports every problem of a definition at once and returns the canonical document that would be stored.
	 */
	private JsonNode requireValid(McpCall call, JsonNode definition) {
		List<McpProblemDetail> problems = McpProblems.detail(validator.collectProblems(call.projectId(), definition));
		if (!problems.isEmpty()) {
			throw McpToolError.invalid(problems);
		}
		return validator.validate(call.projectId(), definition).definition();
	}

	private void requireNameFree(McpCall call, String name, UUID exceptDashboardId) {
		boolean taken = dashboardService.list(call.userId(), call.projectId()).stream()
			.anyMatch((existing) -> existing.name().equals(name) && !existing.id().equals(exceptDashboardId));
		if (taken) {
			throw new ApiException(HttpStatus.CONFLICT, "name_taken", "A dashboard with this name already exists");
		}
	}

	private static String requireName(String name) {
		String stripped = name == null ? "" : name.strip();
		if (stripped.isEmpty() || stripped.length() > DashboardDefinitionValidator.MAX_NAME_LENGTH) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_argument",
				"name must be 1 to " + DashboardDefinitionValidator.MAX_NAME_LENGTH + " characters");
		}
		return stripped;
	}

	private static WriteOrigin origin(McpCall call) {
		return WriteOrigin.mcp(call.tokenName());
	}

	private String path(ProjectAccess access, UUID dashboardId) {
		if (dashboardId == null) {
			return null;
		}
		return orgRepository.findById(access.project().getOrgId())
			.map((org) -> "/" + org.getSlug() + "/" + access.project().getSlug() + "/dashboards/" + dashboardId)
			.orElseThrow(() -> new IllegalStateException("Project " + access.project().getId() + " has no org"));
	}

	/**
	 * Runs the panels a write touched (all of them when {@code panelIds} is {@code null}) over the dashboard's own time
	 * range, so a panel that shows nothing is reported while the model can still fix it. Only a few panels are run per
	 * write to keep it quick. This runs after the save has committed, so an unexpected failure of one panel is logged
	 * and reported as a warning instead of failing the write.
	 */
	private List<String> warnings(McpCall call, JsonNode definition, Collection<String> panelIds) {
		List<String> warnings = new ArrayList<>();
		Map<String, Object> variables = new LinkedHashMap<>();
		definition.path("variables").forEach((variable) -> {
			if (variable.hasNonNull("default")) {
				variables.put(variable.path("name").asString(), jsonMapper.treeToValue(variable.get("default"),
					Object.class));
			}
		});
		Map<String, String> time = new LinkedHashMap<>();
		definition.path("time").properties().forEach((entry) -> time.put(entry.getKey(), entry.getValue().asString()));
		int selected = 0;
		for (JsonNode panel : definition.path("panels")) {
			String id = panel.path("id").asString();
			if (DashboardPanels.ROW.equals(panel.path("type").asString()) || panelIds != null
				&& !panelIds.contains(id)) {
				continue;
			}
			selected++;
			if (selected > MAX_CHECKED_PANELS) {
				continue;
			}
			try {
				McpPanelPreview preview = previewer.preview(call.userId(), call.projectId(), panel, time, variables);
				if (Boolean.TRUE.equals(preview.empty())) {
					warnings.add("Panel " + id + " returned no data for " + time.get("from") + " to " + time.get("to")
						+ (preview.hints() == null ? "" : ". " + String.join(" ", preview.hints())));
				}
			} catch (ApiException failure) {
				warnings.add("Panel " + id + " could not be checked for data: " + failure.getMessage());
			} catch (RuntimeException failure) {
				LOGGER.warn("Panel {} of project {} could not be checked after a save", id, call.projectId(), failure);
				warnings.add("Panel " + id + " could not be checked for data");
			}
		}
		if (selected > MAX_CHECKED_PANELS) {
			warnings.add("Only " + MAX_CHECKED_PANELS + " of " + selected
				+ " panels were checked for data; use preview_panel for the rest");
		}
		return warnings;
	}
}
