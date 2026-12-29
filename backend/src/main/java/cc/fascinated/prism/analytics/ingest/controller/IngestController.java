package cc.fascinated.prism.analytics.ingest.controller;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.ingest.dto.IngestBody;
import cc.fascinated.prism.analytics.ingest.dto.IngestRequest;
import cc.fascinated.prism.analytics.ingest.dto.IngestResponse;
import cc.fascinated.prism.analytics.ingest.service.IngestService;
import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.common.web.ApiPaths;
import cc.fascinated.prism.common.web.ip.ClientIpResolver;
import cc.fascinated.prism.identity.apikey.model.ApiKeyKind;
import cc.fascinated.prism.identity.apikey.model.ApiKeyPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The public ingest endpoint. It authenticates with an API key itself, so it needs no session.
 */
@RestController
public class IngestController {

	private static final Logger LOGGER = LoggerFactory.getLogger(IngestController.class);
	private static final int STREAM_BUFFER_BYTES = 8192;

	private final IngestService ingestService;
	private final IngestProperties properties;
	private final ClientIpResolver clientIpResolver;

	public IngestController(IngestService ingestService, IngestProperties properties,
		ClientIpResolver clientIpResolver) {
		this.ingestService = ingestService;
		this.properties = properties;
		this.clientIpResolver = clientIpResolver;
	}

	/**
	 * Accepts one batch of events and metric points. The body is read raw (JSON, optionally gzip, any content type so
	 * {@code sendBeacon} works) because a PUBLIC key may live inside it. A key in the {@code Authorization} header is
	 * checked before the body is read at all.
	 *
	 * @param request the raw servlet request
	 * @return accepted counts and per-item rejections
	 */
	@Operation(summary = "Ingest a batch of events and metrics",
		description = "Send the same `batch_id` again to retry a batch.",
		security = @SecurityRequirement(name = "apiKey"),
		requestBody = @RequestBody(required = true,
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
				schema = @Schema(implementation = IngestRequest.class))),
		responses = {
			@ApiResponse(responseCode = "200", description = "Batch handled"),
			@ApiResponse(responseCode = "400"),
			@ApiResponse(responseCode = "401"),
			@ApiResponse(responseCode = "403"),
			@ApiResponse(responseCode = "409"),
			@ApiResponse(responseCode = "413"),
			@ApiResponse(responseCode = "503")
		})
	@PostMapping(value = ApiPaths.INGEST, produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_PROBLEM_JSON_VALUE})
	public IngestResponse ingest(HttpServletRequest request) {
		String origin = request.getHeader("Origin");
		ApiKeyPrincipal principal = ingestService.authenticateHeader(request.getHeader("Authorization"), origin);
		IngestBody body = readBody(request);
		if (principal == null) {
			principal = ingestService.authenticateBody(body.bytes(), origin);
		}
		Optional<String> browserAddress = principal.kind() == ApiKeyKind.PUBLIC
			? clientIpResolver.resolveForwarded(request) : Optional.empty();
		return ingestService.ingest(principal, body, browserAddress);
	}

	/**
	 * Reads the body, gunzipping it when the client compressed it, and refuses anything over the size limit. The limit
	 * is checked on the decompressed bytes too, so a small gzip bomb cannot expand past it.
	 *
	 * @param request the raw servlet request
	 * @return the decompressed body; when it could not be read, an empty body carrying the failure, which is reported
	 *         only after the key was checked
	 * @throws ApiException 413 {@code batch_too_large} when the body exceeds the limit
	 */
	private IngestBody readBody(HttpServletRequest request) {
		int limit = properties.maxBodyBytes();
		if (request.getContentLengthLong() > limit) {
			throw tooLarge();
		}
		boolean gzip = "gzip".equalsIgnoreCase(request.getHeader("Content-Encoding"));
		long declaredLength = request.getContentLengthLong();
		try (InputStream stream = gzip ? new GZIPInputStream(request.getInputStream(), STREAM_BUFFER_BYTES)
			: request.getInputStream()) {
			byte[] bytes;
			if (!gzip && declaredLength >= 0) {
				bytes = new byte[(int) declaredLength];
				int read = stream.readNBytes(bytes, 0, bytes.length);
				if (read < bytes.length) {
					bytes = Arrays.copyOf(bytes, read);
				}
			} else {
				bytes = stream.readNBytes(limit + 1);
				if (bytes.length > limit) {
					throw tooLarge();
				}
			}
			return new IngestBody(bytes, null);
		} catch (ZipException | EOFException exception) {
			if (!gzip) {
				return unreadableBody(exception);
			}
			LOGGER.debug("Ingest body is not valid gzip", exception);
			return new IngestBody(new byte[0],
				new ApiException(HttpStatus.BAD_REQUEST, "invalid_batch", "The body is not valid gzip", exception));
		} catch (IOException exception) {
			return unreadableBody(exception);
		}
	}

	private static IngestBody unreadableBody(IOException cause) {
		LOGGER.debug("Ingest body could not be read", cause);
		return new IngestBody(new byte[0], new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "body_unreadable",
			"The request body could not be read. Send the batch again", cause));
	}

	private ApiException tooLarge() {
		return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "batch_too_large",
			"The request body is larger than " + properties.maxBodyBytes() + " bytes");
	}
}
