package cc.fascinated.prism.common.web;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.analytics.ingest.controller.IngestController;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/**
 * Refuses JSON request bodies above {@link WebProperties#maxJsonBodySize()} before anything parses them, so a huge
 * body is never deserialized into memory. The body is read once, capped, and replayed to the controller. The ingest
 * endpoint is exempt because it reads and bounds its own (possibly compressed) body.
 */
@Component
public class JsonBodyLimitFilter extends OncePerRequestFilter {

	private final long limit;
	private final HandlerExceptionResolver exceptionResolver;

	public JsonBodyLimitFilter(WebProperties properties,
		@Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
		this.limit = properties.maxJsonBodySize().toBytes();
		this.exceptionResolver = exceptionResolver;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return IngestController.PATH.equals(request.getRequestURI()) || !isJson(request.getContentType());
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
		throws ServletException, IOException {
		if (request.getContentLengthLong() > limit) {
			reject(request, response);
			return;
		}
		byte[] body = request.getInputStream().readNBytes((int) limit + 1);
		if (body.length > limit) {
			reject(request, response);
			return;
		}
		chain.doFilter(new ReplayedBodyRequest(request, body), response);
	}

	private void reject(HttpServletRequest request, HttpServletResponse response) {
		exceptionResolver.resolveException(request, response, null, new ApiException(HttpStatus.CONTENT_TOO_LARGE,
			"request_too_large", "The request body can be at most " + limit / 1024 + " KB"));
	}

	private static boolean isJson(String contentType) {
		if (contentType == null) {
			return false;
		}
		try {
			MediaType mediaType = MediaType.parseMediaType(contentType);
			return "application".equals(mediaType.getType())
				&& ("json".equals(mediaType.getSubtype()) || mediaType.getSubtype().endsWith("+json"));
		} catch (InvalidMediaTypeException exception) {
			return false;
		}
	}

	private static final class ReplayedBodyRequest extends HttpServletRequestWrapper {

		private final byte[] body;

		private ReplayedBodyRequest(HttpServletRequest request, byte[] body) {
			super(request);
			this.body = body;
		}

		@Override
		public ServletInputStream getInputStream() {
			ByteArrayInputStream source = new ByteArrayInputStream(body);
			return new ServletInputStream() {
				@Override
				public boolean isFinished() {
					return source.available() == 0;
				}

				@Override
				public boolean isReady() {
					return true;
				}

				@Override
				public void setReadListener(ReadListener readListener) {
					throw new UnsupportedOperationException("Asynchronous reads are not supported");
				}

				@Override
				public int read() {
					return source.read();
				}

				@Override
				public int read(byte[] buffer, int offset, int length) {
					return source.read(buffer, offset, length);
				}
			};
		}

		@Override
		public BufferedReader getReader() {
			String encoding = getCharacterEncoding();
			Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
			return new BufferedReader(new InputStreamReader(getInputStream(), charset));
		}
	}
}
