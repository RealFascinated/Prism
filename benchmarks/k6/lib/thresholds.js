/**
 * k6 only reports a tagged sub-metric in the summary when a threshold names it. These helpers declare empty
 * thresholds for every metric and tag combination a scenario produces, so the summary carries each one and the
 * runner does the pass/fail judgement.
 */

function tagSelector(tags) {
	return Object.entries(tags)
		.map(([name, value]) => `${name}:${value}`)
		.join(",");
}

/** Empty thresholds for each metric crossed with each tag set. */
export function track(metricNames, tagSets) {
	const thresholds = {};
	for (const metricName of metricNames) {
		thresholds[metricName] = [];
		for (const tags of tagSets) {
			thresholds[`${metricName}{${tagSelector(tags)}}`] = [];
		}
	}
	return thresholds;
}

export const HTTP_METRICS = ["http_req_duration", "http_req_failed", "http_reqs"];

export const INGEST_METRICS = [
	"events_accepted",
	"events_rejected",
	"events_rejected_actor_context",
	"events_rejected_unexpected",
	"events_failed",
];
