-- Open and pending sessions of a published actor kind, so a publication replays them without scanning actor_sessions.
CREATE TABLE actor_open_actors (
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	actor_kind text NOT NULL,
	actor_id   text NOT NULL,
	PRIMARY KEY (project_id, actor_kind, actor_id)
);
ALTER TABLE actor_kinds ADD COLUMN open_actors_initialized boolean NOT NULL DEFAULT false;
