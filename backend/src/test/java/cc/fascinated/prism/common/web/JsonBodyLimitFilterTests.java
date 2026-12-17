package cc.fascinated.prism.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import cc.fascinated.prism.common.exception.ApiException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;
import org.springframework.web.servlet.HandlerExceptionResolver;

class JsonBodyLimitFilterTests {

	private final HandlerExceptionResolver resolver = mock(HandlerExceptionResolver.class);
	private final FilterChain chain = mock(FilterChain.class);
	private final JsonBodyLimitFilter filter = new JsonBodyLimitFilter(new WebProperties(DataSize.ofBytes(16)),
		resolver);

	private static MockHttpServletRequest json(String path, String body, boolean declareLength) {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", path) {
			@Override
			public long getContentLengthLong() {
				return declareLength ? super.getContentLengthLong() : -1;
			}
		};
		request.setContentType("application/json");
		request.setContent(body.getBytes(StandardCharsets.UTF_8));
		return request;
	}

	@Test
	void passesSmallBodiesThroughAndReplaysThem() throws Exception {
		filter.doFilter(json("/api/v1/x", "{\"a\":1}", true), new MockHttpServletResponse(), chain);
		ArgumentCaptor<ServletRequest> forwarded = ArgumentCaptor.forClass(ServletRequest.class);
		verify(chain).doFilter(forwarded.capture(), any());
		assertThat(new String(forwarded.getValue().getInputStream().readAllBytes(), StandardCharsets.UTF_8))
			.isEqualTo("{\"a\":1}");
	}

	@ParameterizedTest(name = "declared length: {0}")
	@ValueSource(booleans = {true, false})
	void rejectsABodyOverTheLimitWhetherOrNotItsLengthIsDeclared(boolean declareLength) throws Exception {
		filter.doFilter(json("/api/v1/x", "x".repeat(17), declareLength), new MockHttpServletResponse(), chain);
		assertRejected();
	}

	@Test
	void leavesTheIngestEndpointAndNonJsonBodiesAlone() throws Exception {
		filter.doFilter(json("/api/v1/ingest", "x".repeat(17), true), new MockHttpServletResponse(), chain);
		MockHttpServletRequest multipart = json("/api/v1/x", "x".repeat(17), true);
		multipart.setContentType("multipart/form-data; boundary=a");
		filter.doFilter(multipart, new MockHttpServletResponse(), chain);
		verify(chain, times(2)).doFilter(any(), any());
	}

	private void assertRejected() throws Exception {
		ArgumentCaptor<Exception> failure = ArgumentCaptor.forClass(Exception.class);
		verify(resolver).resolveException(any(), any(), isNull(), failure.capture());
		assertThat(failure.getValue()).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo("request_too_large"));
		verify(chain, never()).doFilter(any(), any());
	}
}
