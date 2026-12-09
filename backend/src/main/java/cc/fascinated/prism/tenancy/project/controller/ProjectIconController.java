package cc.fascinated.prism.tenancy.project.controller;

import cc.fascinated.prism.common.security.AuthenticatedUser;
import cc.fascinated.prism.common.security.CurrentUser;
import cc.fascinated.prism.common.web.CsrfHeader;
import cc.fascinated.prism.common.web.SessionRequired;
import cc.fascinated.prism.tenancy.project.dto.ProjectResponse;
import cc.fascinated.prism.tenancy.project.icon.IconProcessor;
import cc.fascinated.prism.tenancy.project.icon.ProjectIconService;
import cc.fascinated.prism.tenancy.project.icon.ProjectIconService.IconDownload;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/projects/{projectId}/icon")
public class ProjectIconController {

	private final ProjectIconService iconService;

	public ProjectIconController(ProjectIconService iconService) {
		this.iconService = iconService;
	}

	@Operation(summary = "Set the project icon", description = "PNG, JPEG or WebP, up to 5 MB and 4096 x 4096 pixels. It is cropped to a square and stored as 256 x 256")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "200", description = "The updated project")
	@ApiResponse(responseCode = "400", description = "Not a valid image")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@ApiResponse(responseCode = "413", description = "The image is too large")
	@PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ProjectResponse set(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		@RequestPart("file") MultipartFile file) throws IOException {
		return iconService.setIcon(currentUser.id(), projectId, file.getBytes());
	}

	@Operation(summary = "Remove the project icon")
	@SessionRequired
	@CsrfHeader
	@ApiResponse(responseCode = "204", description = "The icon is removed, or there was none")
	@ApiResponse(responseCode = "403")
	@ApiResponse(responseCode = "404")
	@ApiResponse(responseCode = "409")
	@DeleteMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void remove(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId) {
		iconService.removeIcon(currentUser.id(), projectId);
	}

	@Operation(summary = "Get the project icon")
	@SessionRequired
	@ApiResponse(responseCode = "200", description = "The icon as a 256 x 256 WebP", content = @Content(mediaType = IconProcessor.CONTENT_TYPE, schema = @Schema(type = "string", format = "binary")))
	@ApiResponse(responseCode = "304", description = "The icon has not changed", content = @Content)
	@ApiResponse(responseCode = "404")
	@GetMapping
	public ResponseEntity<byte[]> get(@CurrentUser AuthenticatedUser currentUser, @PathVariable UUID projectId,
		WebRequest request) {
		IconDownload icon = iconService.getIcon(currentUser.id(), projectId);
		if (request.checkNotModified(icon.etag())) {
			return null;
		}
		return ResponseEntity.ok().contentType(MediaType.parseMediaType(IconProcessor.CONTENT_TYPE)).eTag(icon.etag())
			.cacheControl(CacheControl.maxAge(Duration.ZERO).cachePrivate().mustRevalidate())
			.body(icon.content().get());
	}
}
