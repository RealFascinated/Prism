package cc.fascinated.prism.analytics.query.compiler.shared;

import static cc.fascinated.prism.analytics.query.compiler.shared.QueryErrors.invalid;

import cc.fascinated.prism.analytics.ingest.config.IngestProperties;
import cc.fascinated.prism.analytics.query.compiler.shared.model.FilterOperator;
import cc.fascinated.prism.analytics.query.compiler.shared.model.WireNamed;
import cc.fascinated.prism.analytics.query.config.QueryProperties;
import cc.fascinated.prism.analytics.query.dto.QueryFilter;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/**
 * Compiles one {@link QueryFilter} to a ClickHouse condition with every value as a query parameter. What the filter
 * reads (a property of an event, a label of a series) is decided by the caller through the two expression functions, so
 * events and metrics share the operators and their rules.
 */
@Component
public class FilterSql {

	private final QueryProperties queryProperties;
	private final IngestProperties ingestProperties;

	public FilterSql(QueryProperties queryProperties, IngestProperties ingestProperties) {
		this.queryProperties = queryProperties;
		this.ingestProperties = ingestProperties;
	}

	/**
	 * Compiles a filter.
	 *
	 * @param filter            the filter from the request
	 * @param name              prefix of the parameter names this filter adds
	 * @param parameters        receives the filter's parameters
	 * @param textExpression    reads a field of the filter as text, given the request's field name
	 * @param numericExpression reads a field as a number, given the request's field name
	 * @throws cc.fascinated.prism.common.exception.ApiException 400 {@code invalid_query} for a bad operator or value
	 */
	public String compile(QueryFilter filter, String name, Map<String, Object> parameters,
		Function<String, String> textExpression, Function<String, String> numericExpression) {
		if (filter == null) {
			throw invalid("filters cannot contain null");
		}
		FilterOperator operator = WireNamed.parse(FilterOperator.class, filter.op(), "op");
		switch (operator) {
			case GT, LT -> {
				String expression = numericExpression.apply(filter.property());
				parameters.put(name, requireNumber(filter.value()).doubleValue());
				return expression + (operator == FilterOperator.GT ? " > " : " < ") + "{" + name + ":Float64}";
			}
			case IN -> {
				String expression = textExpression.apply(filter.property());
				if (!(filter.value() instanceof List<?> values) || values.isEmpty()
					|| values.size() > queryProperties.maxInValues()) {
					throw invalid("in needs a list of 1 to " + queryProperties.maxInValues() + " values");
				}
				List<String> placeholders = new ArrayList<>();
				for (int position = 0; position < values.size(); position++) {
					String parameterName = name + "_" + position;
					parameters.put(parameterName, scalarText(values.get(position)));
					placeholders.add("{" + parameterName + ":String}");
				}
				return expression + " IN (" + String.join(", ", placeholders) + ")";
			}
			case CONTAINS -> {
				String expression = textExpression.apply(filter.property());
				parameters.put(name, scalarText(filter.value()));
				return "positionUTF8(" + expression + ", {" + name + ":String}) > 0";
			}
			case STARTS_WITH, ENDS_WITH -> {
				String expression = textExpression.apply(filter.property());
				parameters.put(name, scalarText(filter.value()));
				return (operator == FilterOperator.STARTS_WITH ? "startsWith(" : "endsWith(") + expression + ", {" + name
					+ ":String})";
			}
				case EQ, NEQ -> {
					String expression = textExpression.apply(filter.property());
					parameters.put(name, scalarText(filter.value()));
					return expression + (operator == FilterOperator.EQ ? " = " : " != ") + "{" + name + ":String}";
				}
				default -> throw new IllegalStateException("No SQL for filter operator " + operator);
		}
	}

	private String scalarText(Object value) {
		String text;
		if (value instanceof String string) {
			text = string;
		} else if (value instanceof Boolean || value instanceof Number) {
			text = value instanceof Number number ? new BigDecimal(number.toString()).stripTrailingZeros().toPlainString()
				: value.toString();
		} else {
			throw invalid("filter values must be strings, numbers or booleans");
		}
		if (text.length() > ingestProperties.maxStringLength()) {
			throw invalid("filter values can be at most " + ingestProperties.maxStringLength() + " characters");
		}
		return text;
	}

	private static Number requireNumber(Object value) {
		if (value instanceof Number number) {
			return number;
		}
		throw invalid("gt and lt need a number");
	}
}
