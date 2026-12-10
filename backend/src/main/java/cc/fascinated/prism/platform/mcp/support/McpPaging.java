package cc.fascinated.prism.platform.mcp.support;

import cc.fascinated.prism.common.exception.ApiException;
import cc.fascinated.prism.platform.mcp.dto.McpPage;
import java.util.List;
import org.springframework.http.HttpStatus;

/**
 * The paging every list tool uses: a limit of 1 to 50 (20 by default) and an opaque cursor from the previous page.
 */
public final class McpPaging {

	public static final int DEFAULT_LIMIT = 20;
	public static final int MAX_LIMIT = 50;

	/**
	 * Applies the default and checks the bounds of a requested page size.
	 *
	 * @param requested the limit argument, or {@code null}
	 * @return the page size to use
	 * @throws ApiException 400 {@code invalid_limit} outside 1 to 50
	 */
	public static int limit(Integer requested) {
		if (requested == null) {
			return DEFAULT_LIMIT;
		}
		if (requested < 1 || requested > MAX_LIMIT) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_limit",
				"limit must be between 1 and " + MAX_LIMIT);
		}
		return requested;
	}

	/**
	 * Cuts one page out of a complete list.
	 *
	 * @param all every item, in order
	 * @param limit the limit argument, or {@code null}
	 * @param cursor the {@code nextCursor} of the previous page, or {@code null} for the first page
	 * @return the page, with a cursor when more items follow
	 * @throws ApiException 400 {@code invalid_limit} or {@code invalid_cursor}
	 */
	public static <T> McpPage<T> slice(List<T> all, Integer limit, String cursor) {
		int pageSize = limit(limit);
		int offset = 0;
		if (cursor != null && !cursor.isBlank()) {
			try {
				offset = Integer.parseInt(cursor.strip());
			} catch (NumberFormatException invalid) {
				throw invalidCursor();
			}
			if (offset < 0) {
				throw invalidCursor();
			}
		}
		int end = (int) Math.min((long) offset + pageSize, all.size());
		List<T> items = offset >= all.size() ? List.of() : all.subList(offset, end);
		return new McpPage<>(items, end < all.size() ? String.valueOf(end) : null);
	}

	private static ApiException invalidCursor() {
		return new ApiException(HttpStatus.BAD_REQUEST, "invalid_cursor", "cursor must be a nextCursor from a previous page");
	}
}
