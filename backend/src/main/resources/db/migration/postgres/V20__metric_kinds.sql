-- One kind per metric name. The first series reported under a name fixes its kind; later series of the name must match.
CREATE TABLE metric_kinds (
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	metric     text NOT NULL,
	kind       text NOT NULL CHECK (kind IN ('counter', 'gauge', 'histogram')),
	PRIMARY KEY (project_id, metric)
);
