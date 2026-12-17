/** The dashboard requests the eval gives the model, each against whatever data the project really has. */
export const PROMPTS: string[] = [
	"Build a dashboard with a time series of active sessions over time.",
	"Build a dashboard with a table of the top 5 events by count.",
	"Build a dashboard with a pie chart showing each event's share of all events.",
	"Build a dashboard with a stat panel for p95 latency, colored by thresholds (green when good, red when slow). Use a numeric property that looks like a duration.",
	"Build a dashboard with total event count as a stat and the same count over time as a time series.",
	"Build a dashboard with event counts over time split by the most useful string property.",
	"Build a dashboard with a row called 'Traffic' holding a time series of all events and a table of the 10 most common event names.",
	"Build a dashboard with a variable that filters every panel by one string property, and two panels that use it.",
	"Build a dashboard that shows daily unique actors over the last 30 days.",
	"Build a dashboard with a variable that picks one actor by actor_id, and a time series of that actor's events per day.",
	"Build a dashboard with an overview: one stat per most common event, plus one time series of all events with a 5 minute refresh.",
	"If the project has metrics, build a dashboard with a request rate per second grouped by a label, a p95 latency from a histogram, and the latest value of a gauge. Use only metrics list_metrics returns.",
	"Build a dashboard with one chart that shows the p50, p95 and p99 of a duration or latency number from one event or metric in the same time series.",
	"If the project has a histogram metric, build a dashboard with a heatmap showing how its values are distributed over time. Use only metrics list_metrics returns.",
	"If the project has an actor kind (list_actor_kinds), build a dashboard with a stat of 30-day retention at horizon 7 days for its cohorts, and a time series of its daily active actors. Use only the kinds and streams list_actor_kinds returns.",
	"If the project has metrics, build a dashboard mixing a per-minute rate of a counter, a p95 latency from a histogram and a bytes gauge, each with a display format that matches its unit and its per setting.",
];
