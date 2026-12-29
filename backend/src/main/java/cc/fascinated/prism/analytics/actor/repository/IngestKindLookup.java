package cc.fascinated.prism.analytics.actor.repository;

import cc.fascinated.prism.analytics.actor.model.ActorKindRules;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

interface IngestKindLookup {

	/**
	 * Reads the published rules of several kinds of a project together with every fenced kind of it, so one query tells
	 * ingest both whether the project is fenced and the rules its batch needs. An empty list of names reads only the
	 * fenced kinds. It runs for every batch, so it does not set up an ORM query.
	 *
	 * @param projectId the project
	 * @param kinds the kind names to read
	 * @return the rules of the kinds the project has enabled among the names, plus every fenced kind
	 */
	List<ActorKindRules> findRulesOfKindsOrFenced(UUID projectId, Collection<String> kinds);
}
