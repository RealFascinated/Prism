package cc.fascinated.prism.support;

import cc.fascinated.prism.analytics.actor.engine.ActorPins;
import cc.fascinated.prism.analytics.actor.engine.RoutedNames;
import java.util.List;

/**
 * Pins for tests that compile statements without running them.
 */
public final class TestPins {

	public static final ActorPins PINS = new ActorPins(1, 1, List.of(1L), 0, 0, List.of(), 0, 0,
		RoutedNames.NONE);
}
