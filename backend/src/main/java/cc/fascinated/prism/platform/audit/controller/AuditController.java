package cc.fascinated.prism.platform.audit.controller;

import cc.fascinated.prism.platform.audit.dto.AuditEventPage;
import cc.fascinated.prism.platform.audit.model.AuditQuery;
import cc.fascinated.prism.platform.audit.service.AuditService;
import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.SessionRequired;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.Instant;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AuditController {

	private final AuditService auditService;

	public AuditController(AuditService auditService) {
		this.auditService = auditService;
	}

	@Operation(summary = "List an organisation's audit events", description = "Newest first. Owners and admins only")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "A page of events and the cursor of the next page")
	@ApiResponse(responseCode = "400")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@GetMapping("/api/v1/orgs/{orgId}/audit-events")
	public AuditEventPage listForOrg(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID orgId,
		@Parameter(description = "Only actions starting with this text, such as project.")
		@RequestParam(required = false) String action,
		@Parameter(description = "Only events by this user") @RequestParam(required = false) UUID actor,
		@Parameter(description = "Only events of this project") @RequestParam(required = false) UUID project,
		@Parameter(description = "Only events at or after this time") @RequestParam(required = false) Instant from,
		@Parameter(description = "Only events before this time") @RequestParam(required = false) Instant to,
		@Parameter(description = "The nextCursor of the previous page") @RequestParam(required = false) String cursor,
		@Parameter(description = "Events per page") @RequestParam(required = false) Integer limit) {
		return auditService.listForOrg(currentUser.id(), orgId,
			new AuditQuery(orgId, action, actor, project, from, to, cursor, limit));
	}
}
