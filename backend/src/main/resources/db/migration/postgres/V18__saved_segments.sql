-- Saved segments: named, reusable actor predicates. The predicate is a bounded typed tree that the query compiler turns
-- into ClickHouse conditions at query time; no member IDs are stored, so membership is always computed from events.
CREATE TABLE saved_segments (
	id uuid PRIMARY KEY DEFAULT uuidv7(),
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	revision bigint NOT NULL DEFAULT 1,
	updated_at timestamptz NOT NULL,
	name text NOT NULL,
	kind text NOT NULL,
	predicate jsonb NOT NULL,
	CONSTRAINT saved_segments_project_id_name_key UNIQUE (project_id, name),
	CONSTRAINT saved_segments_revision_check CHECK (revision >= 1),
	CONSTRAINT saved_segments_name_check CHECK (char_length(name) BETWEEN 1 AND 64),
	CONSTRAINT saved_segments_kind_check CHECK (kind = 'actors')
);

CREATE INDEX saved_segments_project_id_idx ON saved_segments (project_id);
