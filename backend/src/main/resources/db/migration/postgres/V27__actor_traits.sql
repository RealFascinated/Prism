-- Latest trait snapshot of each actor. The newest snapshot by event time, then trait revision, replaces the row.
CREATE TABLE actor_traits (
	project_id     uuid        NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	actor_kind     text        NOT NULL,
	actor_id       text        NOT NULL,
	traits         jsonb       NOT NULL,
	observed_at    timestamptz NOT NULL,
	trait_revision uuid        NOT NULL,
	PRIMARY KEY (project_id, actor_kind, actor_id)
);
