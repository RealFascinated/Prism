-- Prism Postgres schema, derived from plans/schemas.md.

CREATE EXTENSION IF NOT EXISTS citext;

CREATE TABLE users (
	id                    uuid PRIMARY KEY DEFAULT uuidv7(),
	email                 citext NOT NULL UNIQUE,
	email_verified_at     timestamptz,                   -- set when the address is proven (invite accepted or verification link used)
	password_hash         text NOT NULL,                 -- Argon2id
	display_name          text NOT NULL,
	totp_secret_encrypted bytea,                         -- null until enrolment starts
	totp_enabled_at       timestamptz,                   -- null until first code verified; 2FA is optional per user
	totp_last_counter     bigint,                        -- last accepted TOTP time counter (replay protection)
	created_at            timestamptz NOT NULL DEFAULT now(),
	updated_at            timestamptz NOT NULL DEFAULT now(),
	disabled_at           timestamptz,
	role                  text NOT NULL DEFAULT 'USER' CHECK (role IN ('USER','ADMIN')) -- instance-level role: ADMIN for the first-setup user; gates the self-monitoring admin dashboard
);

CREATE TABLE user_recovery_codes (
	id         uuid PRIMARY KEY DEFAULT uuidv7(),
	user_id    uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
	code_hash  text NOT NULL,                            -- Argon2id of the random code
	used_at    timestamptz,
	created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX user_recovery_codes_user_id_idx ON user_recovery_codes (user_id) WHERE used_at IS NULL;

CREATE TABLE orgs (
	id         uuid PRIMARY KEY DEFAULT uuidv7(),
	slug       text NOT NULL UNIQUE,
	name       text NOT NULL,
	created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE org_members (
	org_id     uuid NOT NULL REFERENCES orgs (id) ON DELETE CASCADE,
	user_id    uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
	role       text NOT NULL CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER')),
	created_at timestamptz NOT NULL DEFAULT now(),
	PRIMARY KEY (org_id, user_id)
);
CREATE INDEX org_members_user_id_idx ON org_members (user_id);

CREATE TABLE projects (
	id             uuid PRIMARY KEY DEFAULT uuidv7(),
	org_id         uuid NOT NULL REFERENCES orgs (id) ON DELETE CASCADE,
	slug           text NOT NULL,
	name           text NOT NULL,
	retention_days integer NOT NULL DEFAULT 395 CHECK (retention_days BETWEEN 1 AND 1825), -- per-project event retention; decided: capped at 5 years, no keep-forever
	created_at     timestamptz NOT NULL DEFAULT now(),
	archived_at    timestamptz,                          -- set = archived: ingest returns 403, API keys stop working, read-only but viewable in the UI
	UNIQUE (org_id, slug),
	UNIQUE (id, org_id)                                  -- target for the composite FK below
);

-- A project member must also be a member of the project's org (enforced by the database).
CREATE TABLE project_members (
	project_id uuid NOT NULL,
	org_id     uuid NOT NULL,
	user_id    uuid NOT NULL,
	role       text NOT NULL CHECK (role IN ('VIEWER', 'EDITOR', 'ADMIN')),
	created_at timestamptz NOT NULL DEFAULT now(),
	PRIMARY KEY (project_id, user_id),
	FOREIGN KEY (project_id, org_id) REFERENCES projects (id, org_id) ON DELETE CASCADE,
	FOREIGN KEY (org_id, user_id)    REFERENCES org_members (org_id, user_id) ON DELETE CASCADE
);
CREATE INDEX project_members_user_id_idx ON project_members (user_id);
CREATE INDEX project_members_org_user_idx ON project_members (org_id, user_id); -- backs the (org_id, user_id) FK

CREATE TABLE invites (
	id          uuid PRIMARY KEY DEFAULT uuidv7(),
	org_id      uuid NOT NULL REFERENCES orgs (id) ON DELETE CASCADE,
	email       citext NOT NULL,
	org_role    text NOT NULL CHECK (org_role IN ('ADMIN', 'MEMBER')),
	token_hash  bytea NOT NULL UNIQUE,                   -- SHA-256 of the emailed token
	invited_by  uuid REFERENCES users (id) ON DELETE SET NULL,
	expires_at  timestamptz NOT NULL,
	accepted_at timestamptz,
	revoked_at  timestamptz,
	created_at  timestamptz NOT NULL DEFAULT now(),
	UNIQUE (id, org_id)                                  -- target for invite_project_grants' composite FK
);
CREATE INDEX invites_org_id_idx ON invites (org_id);
CREATE INDEX invites_invited_by_idx ON invites (invited_by);
-- Only one open invite per email per org.
CREATE UNIQUE INDEX invites_open_email_idx ON invites (org_id, email)
	WHERE accepted_at IS NULL AND revoked_at IS NULL;
-- Creating a new invite revokes any open invite for the same org and email in the same transaction,
-- so an expired, unaccepted invite never blocks a re-invite.
-- The invite and the project must belong to the same org (enforced by the database).
CREATE TABLE invite_project_grants (
	invite_id  uuid NOT NULL,
	project_id uuid NOT NULL,
	org_id     uuid NOT NULL,
	role       text NOT NULL CHECK (role IN ('VIEWER', 'EDITOR', 'ADMIN')),
	PRIMARY KEY (invite_id, project_id),
	FOREIGN KEY (invite_id, org_id)  REFERENCES invites (id, org_id)  ON DELETE CASCADE,
	FOREIGN KEY (project_id, org_id) REFERENCES projects (id, org_id) ON DELETE CASCADE
);
CREATE INDEX invite_project_grants_project_id_idx ON invite_project_grants (project_id);

CREATE TABLE api_keys (
	id              uuid PRIMARY KEY DEFAULT uuidv7(),
	project_id      uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	name            text NOT NULL,
	kind            text NOT NULL CHECK (kind IN ('SECRET', 'PUBLIC')),
	key_prefix      text NOT NULL,                       -- first characters, shown in the UI
	key_hash        bytea NOT NULL UNIQUE,               -- SHA-256 of the full key (looked up on every ingest)
	allowed_origins text[] NOT NULL DEFAULT '{}',        -- PUBLIC keys only: origins allowed for ingest CORS
	created_by      uuid REFERENCES users (id) ON DELETE SET NULL,
	created_at      timestamptz NOT NULL DEFAULT now(),
	last_used_at    timestamptz,                         -- updated at most once per interval, not per request
	revoked_at      timestamptz,
	CHECK (kind <> 'PUBLIC' OR cardinality(allowed_origins) > 0)
);
CREATE INDEX api_keys_project_id_idx ON api_keys (project_id);
CREATE INDEX api_keys_created_by_idx ON api_keys (created_by);

CREATE TABLE dashboards (
	id         uuid PRIMARY KEY DEFAULT uuidv7(),
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,  -- a dashboard belongs to exactly one project
	name       text NOT NULL,
	definition         jsonb NOT NULL,                   -- versioned dashboard document, see below
	definition_version integer NOT NULL DEFAULT 1,       -- schema version of `definition`; a change gets a one-way migration
	created_by uuid REFERENCES users (id) ON DELETE SET NULL,
	created_at timestamptz NOT NULL DEFAULT now(),
	updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX dashboards_project_id_idx ON dashboards (project_id);
CREATE INDEX dashboards_created_by_idx ON dashboards (created_by);

CREATE TABLE user_tokens (
	id         uuid PRIMARY KEY DEFAULT uuidv7(),
	user_id    uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
	kind       text NOT NULL CHECK (kind IN ('EMAIL_VERIFICATION', 'EMAIL_CHANGE', 'PASSWORD_RESET')),
	new_email  citext,                                   -- only for 'EMAIL_CHANGE': the address being verified
	token_hash bytea NOT NULL UNIQUE,                    -- SHA-256 of the emailed token
	expires_at timestamptz NOT NULL,
	used_at    timestamptz,
	created_at timestamptz NOT NULL DEFAULT now(),
	CHECK ((kind = 'EMAIL_CHANGE') = (new_email IS NOT NULL))
);
CREATE INDEX user_tokens_user_id_idx ON user_tokens (user_id);

-- Append-only. No foreign keys, so deleting a user, org or project never blocks or erases history.
CREATE TABLE audit_events (
	id            uuid PRIMARY KEY DEFAULT uuidv7(),
	occurred_at   timestamptz NOT NULL DEFAULT now(),
	actor_user_id uuid,
	org_id        uuid,
	project_id    uuid,
	action        text NOT NULL,                         -- e.g. 'member.invited', 'api_key.revoked', 'login.failed'
	target_type   text,
	target_id     text,
	metadata      jsonb NOT NULL DEFAULT '{}',
	ip            inet,
	user_agent    text
);
CREATE INDEX audit_events_org_id_idx ON audit_events (org_id, occurred_at DESC);
CREATE INDEX audit_events_actor_idx ON audit_events (actor_user_id, occurred_at DESC);
CREATE INDEX audit_events_project_id_idx ON audit_events (project_id, occurred_at DESC);

CREATE TABLE event_definitions (
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	event_name text NOT NULL,
	first_seen timestamptz NOT NULL,
	last_seen  timestamptz NOT NULL,
	PRIMARY KEY (project_id, event_name)
);

CREATE TABLE property_definitions (
	project_id      uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	event_name      text NOT NULL,
	key             text NOT NULL,                       -- flat property key (no dots)
	observed_types  text[] NOT NULL,                     -- e.g. {string,number}
	first_seen      timestamptz NOT NULL,
	last_seen       timestamptz NOT NULL,
	PRIMARY KEY (project_id, event_name, key)
);
