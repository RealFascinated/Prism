package cc.fascinated.prism.analytics.query.compiler.shared;

import cc.fascinated.prism.common.exception.ApiException;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Arrays;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;

/**
 * An enum whose JSON form is a fixed lowercase name. Request fields arrive as strings and are parsed here, so an
 * unknown value is an {@code invalid_query} problem and not a generic unreadable-body error.
 */
public interface WireNamed {

	@JsonValue
	String wireName();

	/**
	 * Finds the constant with the given wire name.
	 *
	 * @param type  the enum to search
	 * @param input the wire name from the request
	 * @param field the request field, for the error message
	 * @return the matching constant
	 * @throws ApiException 400 {@code invalid_query} when the name is unknown
	 */
	static <E extends Enum<E> & WireNamed> E parse(Class<E> type, String input, String field) {
		for (E constant : type.getEnumConstants()) {
			if (constant.wireName().equals(input)) {
				return constant;
			}
		}
		throw new ApiException(HttpStatus.BAD_REQUEST, "invalid_query", field + " must be one of: "
			+ Arrays.stream(type.getEnumConstants()).map(WireNamed::wireName).collect(Collectors.joining(", ")));
	}
}
