package cc.fascinated.prism.analytics.actor.dto;

import cc.fascinated.prism.analytics.actor.model.ActorRules;

public record ActorPresetResponse(String preset, String kind, String label, ActorRules rules) {

	public static ActorPresetResponse of(String preset, ActorRules rules) {
		return new ActorPresetResponse(preset, rules.kind(), rules.label(), rules);
	}
}
