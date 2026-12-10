package cc.fascinated.prism.platform.mcp.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.mcp.dto.McpPage;
import java.util.List;
import org.junit.jupiter.api.Test;

class McpPagingTests {

	private static final List<Integer> NUMBERS = List.of(1, 2, 3, 4, 5);

	@Test
	void defaultsAndBoundsTheLimit() {
		assertThat(McpPaging.limit(null)).isEqualTo(20);
		assertThat(McpPaging.limit(1)).isEqualTo(1);
		assertThat(McpPaging.limit(50)).isEqualTo(50);
		assertThatThrownBy(() -> McpPaging.limit(0)).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_limit"));
		assertThatThrownBy(() -> McpPaging.limit(51)).isInstanceOf(ApiException.class);
	}

	@Test
	void walksThePagesWithCursors() {
		McpPage<Integer> first = McpPaging.slice(NUMBERS, 2, null);
		assertThat(first.items()).containsExactly(1, 2);
		McpPage<Integer> second = McpPaging.slice(NUMBERS, 2, first.nextCursor());
		assertThat(second.items()).containsExactly(3, 4);
		McpPage<Integer> last = McpPaging.slice(NUMBERS, 2, second.nextCursor());
		assertThat(last.items()).containsExactly(5);
		assertThat(last.nextCursor()).isNull();
	}

	@Test
	void rejectsAMalformedCursor() {
		assertThatThrownBy(() -> McpPaging.slice(NUMBERS, 2, "abc")).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_cursor"));
	}
}
