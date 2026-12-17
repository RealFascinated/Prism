package cc.fascinated.prism.analytics.query.compiler.actor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import cc.fascinated.prism.common.exception.ApiException;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class SegmentCompilerTests {

	private static final LocalDate FROM = LocalDate.parse("2026-12-01");
	private static final LocalDate TO = LocalDate.parse("2026-12-31");

	@ParameterizedTest
	@MethodSource("malformedPredicates")
	void validateRefusesPredicatesOutsideTheBounds(SegmentNode predicate) {
		assertThatThrownBy(() -> SegmentCompiler.validate(predicate)).isInstanceOfSatisfying(ApiException.class,
			(exception) -> assertThat(exception.getCode()).isEqualTo("invalid_segment"));
	}

	static Stream<SegmentNode> malformedPredicates() {
		SegmentNode leaf = new SegmentNode.FirstOccurrence("player.join", FROM, TO);
		SegmentNode deepest = new SegmentNode.Not(new SegmentNode.Not(new SegmentNode.Not(new SegmentNode.Not(leaf))));
		SegmentNode pair = new SegmentNode.All(List.of(leaf, leaf));
		return Stream.of(
			new SegmentNode.All(List.of()),
			new SegmentNode.EventCount("player.join", 0, null, FROM, TO),
			new SegmentNode.EventCount("player.join", 3, 2, FROM, TO),
			new SegmentNode.PropertyEquals("player.join", "bad-key", "x", FROM, TO),
			new SegmentNode.FirstOccurrence("player.join", TO, FROM),
			deepest,
			new SegmentNode.All(IntStream.range(0, 9).mapToObj((index) -> leaf).toList()),
			new SegmentNode.All(IntStream.range(0, 8).mapToObj((index) -> pair).toList()));
	}

	@Test
	void validateAcceptsAPredicateWithinItsBounds() {
		SegmentNode predicate = new SegmentNode.All(List.of(
			new SegmentNode.EventCount("player.join", 1, 5, FROM, TO),
			new SegmentNode.Not(new SegmentNode.PropertyEquals("player.join", "platform", "bedrock", FROM, TO))));

		assertThatCode(() -> SegmentCompiler.validate(predicate)).doesNotThrowAnyException();
	}
}
