CREATE TABLE access_tokens (
	id           uuid PRIMARY KEY DEFAULT uuidv7(),
	user_id      uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
	name         text NOT NULL,
	token_prefix text NOT NULL,                          -- first characters of the token after its fixed prefix, for display
	token_hash   text NOT NULL UNIQUE,                   -- sha256 hex of the full token; the token itself is never stored
	scopes       text[] NOT NULL CHECK (cardinality(scopes) > 0 AND scopes <@ ARRAY['dashboards:read', 'dashboards:write']),
	project_ids  uuid[],                                 -- null = every project the user can access
	expires_at   timestamptz,
	last_used_at timestamptz,
	created_at   timestamptz NOT NULL DEFAULT now(),
	UNIQUE (user_id, name)
);
CREATE INDEX access_tokens_user_id_idx ON access_tokens (user_id);
