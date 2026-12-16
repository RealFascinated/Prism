CREATE TABLE actor_kinds (
	id uuid PRIMARY KEY DEFAULT uuidv7(),
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	kind text NOT NULL,
	rules jsonb NOT NULL,
	revision bigint NOT NULL DEFAULT 1,
	pending_rules jsonb,
	receipt_until timestamptz,
	built_at timestamptz,
	history_from timestamptz,
	epoch bigint NOT NULL DEFAULT 0,
	fenced boolean NOT NULL DEFAULT false,
	CONSTRAINT actor_kinds_project_id_kind_key UNIQUE (project_id, kind),
	CONSTRAINT actor_kinds_kind_check CHECK (kind ~ '^[a-z][a-z0-9_]{0,31}$'),
	CONSTRAINT actor_kinds_revision_check CHECK (revision >= 1),
	CONSTRAINT actor_kinds_epoch_check CHECK (epoch >= 0)
);

INSERT INTO actor_kinds (project_id, kind, rules)
SELECT id, 'actor', '{"version":1,"kind":"actor","label":"Actor","keyKinds":["PUBLIC","SECRET"],"identity":{"field":"actor_id","format":"TEXT"},"required":{},"partition":null,"mode":"NONE","streams":[],"inactivitySeconds":null,"activity":[],"acquisition":[]}'::jsonb
FROM projects;
