package cc.fascinated.prism.ingest.controller;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.ingest.config.IngestProperties;
import cc.fascinated.prism.ingest.dto.IngestRequest;
import cc.fascinated.prism.ingest.dto.IngestResponse;
import cc.fascinated.prism.ingest.service.IngestService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The public ingest endpoint. It authenticates with an API key itself, so it needs no session.
 */
@RestController
@RequestMapping("/api/v1")
public class IngestController {

	private final IngestService ingestService;
	private final IngestProperties properties;

	public IngestController(IngestService ingestService, IngestProperties properties) {
		this.ingestService = ingestService;
		this.properties = properties;
	}

	/**
	 * Accepts one batch of events. The body is read raw (JSON, optionally gzip, any content type so
	 * {@code sendBeacon} works) because the key may live inside it.
	 *
	 * @param request the raw servlet request
	 * @return accepted count and per-event rejections
	 */
	@Operation(summary = "Ingest a batch of events",
		description = "Authenticate with `Authorization: Bearer <key>`; PUBLIC keys may send `api_key` in the body. "
			+ "Rejected events are non-retryable; a replayed `batch_id` returns the same 200 shape.",
		security = @SecurityRequirement(name = "apiKey"),
		requestBody = @RequestBody(required = true,
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
				schema = @Schema(implementation = IngestRequest.class))),
		responses = {
			@ApiResponse(responseCode = "200", description = "Batch processed"),
			@ApiResponse(responseCode = "400", description = "invalid_batch", content = @Content(
				mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(responseCode = "401", description = "invalid_key", content = @Content(
				mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(responseCode = "403", description = "project_archived", content = @Content(
				mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(responseCode = "413", description = "batch_too_large", content = @Content(
				mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class))),
			@ApiResponse(responseCode = "503", description = "ingest_unavailable", content = @Content(
				mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = @Schema(implementation = ProblemDetail.class)))
		})
	@PostMapping(value = "/ingest", produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
	public IngestResponse ingest(HttpServletRequest request) {
		byte[] body = readBody(request);
		return ingestService.ingest(request.getHeader("Authorization"), request.getHeader("Origin"), body);
	}

	/**
	 * Reads the body, gunzipping it when the client compressed it, and refuses anything over the size limit. The limit
	 * is checked on the decompressed bytes too, so a small gzip bomb cannot expand past it.
	 *
	 * @param request the raw servlet request
	 * @return the decompressed body, or an empty array when the gzip stream is corrupt
	 * @throws ApiException 413 {@code batch_too_large} when the body exceeds the limit
	 */
	private byte[] readBody(HttpServletRequest request) {
		int limit = properties.maxBodyBytes();
		if (request.getContentLengthLong() > limit) {
			throw tooLarge();
		}
		try (InputStream stream = "gzip".equalsIgnoreCase(request.getHeader("Content-Encoding"))
			? new GZIPInputStream(request.getInputStream()) : request.getInputStream()) {
			ByteArrayOutputStream buffer = new ByteArrayOutputStream();
			byte[] chunk = new byte[8192];
			int read;
			while ((read = stream.read(chunk)) != -1) {
				buffer.write(chunk, 0, read);
				if (buffer.size() > limit) {
					throw tooLarge();
				}
			}
			return buffer.toByteArray();
		} catch (IOException exception) {
			// Unreadable or corrupt gzip: hand the service an unparseable body so auth still runs first.
			return new byte[0];
		}
	}

	private ApiException tooLarge() {
		return new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "batch_too_large",
			"The request body is larger than " + properties.maxBodyBytes() + " bytes");
	}
}
