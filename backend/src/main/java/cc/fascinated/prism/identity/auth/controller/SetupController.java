package cc.fascinated.prism.identity.auth.controller;

import cc.fascinated.prism.identity.auth.dto.SetupRequest;
import cc.fascinated.prism.identity.auth.dto.SetupStatusResponse;
import cc.fascinated.prism.identity.auth.dto.UserResponse;
import cc.fascinated.prism.identity.auth.service.SetupService;
import cc.fascinated.prism.common.web.CsrfHeader;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/setup")
public class SetupController {

	private final SetupService setupService;

	public SetupController(SetupService setupService) {
		this.setupService = setupService;
	}

	@Operation(summary = "Check if setup is open")
	@GetMapping("/status")
	public SetupStatusResponse status() {
		return new SetupStatusResponse(setupService.isSetupRequired());
	}

	@Operation(summary = "Create the first user")
	@CsrfHeader
	@ApiResponse(responseCode = "201", description = "User created")
	@ApiResponse(responseCode = "409")
	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public UserResponse setup(@Valid @RequestBody SetupRequest request) {
		return UserResponse.of(setupService.setup(request.email(), request.password(), request.displayName()));
	}
}
