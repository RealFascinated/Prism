-- Prism Postgres schema, derived from plans/schemas.md.

CREATE EXTENSION IF NOT EXISTS citext;

CREATE TABLE users (
	id                    uuid PRIMARY KEY DEFAULT uuidv7(),
	email                 citext NOT NULL UNIQUE,
	email_verified_at     timestamptz,                   -- set when the address is proven (invite accepted or verification link used)
	password_hash         text NOT NULL,                 -- Argon2id
	display_name          text NOT NULL,
	totp_secret_encrypted bytea,                         -- null until enrolment starts; AES-GCM blob that carries its key id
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
	created_at timestamptz NOT NULL DEFAULT now(),
	deletion_requested_at timestamptz,                   -- set = deletion requested: the org behaves as not found until the background task removes the row
	system     boolean NOT NULL DEFAULT false            -- the single instance-owned org that holds Prism's own metrics; it has no members, only instance admins reach it
);
CREATE UNIQUE INDEX orgs_single_system_idx ON orgs ((true)) WHERE system;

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
	deletion_requested_at timestamptz,                   -- set = deletion requested: the project behaves as not found and its keys stop working until the background task removes the row
	archived_at    timestamptz,                          -- set = archived: ingest returns 403, API keys stop working, read-only but viewable in the UI
	icon_updated_at timestamptz,                         -- set = the project has an icon in object storage at project-icons/{id}.webp; also the cache-busting version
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
CREATE INDEX api_keys_allowed_origins_idx ON api_keys USING gin (allowed_origins)
	WHERE kind = 'PUBLIC' AND revoked_at IS NULL; -- backs the ingest preflight origin lookup

CREATE TABLE dashboards (
	id         uuid PRIMARY KEY DEFAULT uuidv7(),
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,  -- a dashboard belongs to exactly one project
	name       text NOT NULL,
	definition         jsonb NOT NULL,                   -- versioned dashboard document, see plans/schemas.md
	definition_version integer NOT NULL DEFAULT 1,       -- schema version of `definition`; a change gets a one-way migration
	version    integer NOT NULL DEFAULT 1,               -- optimistic concurrency: bumped by every update, which must quote the version it read
	created_by uuid REFERENCES users (id) ON DELETE SET NULL,
	created_at timestamptz NOT NULL DEFAULT now(),
	updated_at timestamptz NOT NULL DEFAULT now(),
	UNIQUE (project_id, name)                            -- also serves lookups by project
);
CREATE INDEX dashboards_created_by_idx ON dashboards (created_by);

-- One immutable snapshot per saved change of a dashboard, newest N kept (prism.dashboard.max-revisions).
CREATE TABLE dashboard_revisions (
	id                   uuid PRIMARY KEY DEFAULT uuidv7(),
	dashboard_id         uuid NOT NULL REFERENCES dashboards (id) ON DELETE CASCADE,
	revision_number      integer NOT NULL,                -- per dashboard, only ever grows, never reused after pruning
	name                 text NOT NULL,
	definition           jsonb NOT NULL,
	definition_version   integer NOT NULL,                -- schema version of `definition`; startup upgrades it like `dashboards.definition`
	created_by           uuid REFERENCES users (id) ON DELETE SET NULL,
	created_at           timestamptz NOT NULL DEFAULT now(),
	restored_from_number integer,                         -- set when the revision was created by restoring an older one
	UNIQUE (dashboard_id, revision_number)
);
CREATE INDEX dashboard_revisions_dashboard_idx ON dashboard_revisions (dashboard_id, revision_number DESC);
CREATE INDEX dashboard_revisions_created_by_idx ON dashboard_revisions (created_by);

CREATE TABLE dashboard_stars (
	dashboard_id uuid NOT NULL REFERENCES dashboards (id) ON DELETE CASCADE,
	user_id      uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
	created_at   timestamptz NOT NULL DEFAULT now(),
	PRIMARY KEY (dashboard_id, user_id)
);
CREATE INDEX dashboard_stars_user_id_idx ON dashboard_stars (user_id);

CREATE TABLE user_tokens (
	id         uuid PRIMARY KEY DEFAULT uuidv7(),
	user_id    uuid NOT NULL REFERENCES users (id) ON DELETE CASCADE,
	kind       text NOT NULL CHECK (kind IN ('EMAIL_VERIFICATION', 'EMAIL_CHANGE', 'PASSWORD_RESET', 'TWO_FACTOR_CHALLENGE')),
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
	created_at    timestamptz NOT NULL DEFAULT now(),
	actor_user_id uuid,
	actor_email   text,                                  -- the actor's address when the event happened, kept after the account is gone
	org_id        uuid,
	project_id    uuid,
	action        text NOT NULL,                         -- e.g. 'invite.created', 'api_key.revoked', 'user.login_failed'
	target_type   text,
	target_id     text,
	detail        jsonb NOT NULL DEFAULT '{}',           -- only non-secret fields, from a fixed list of keys
	ip            inet,
	user_agent    text
);
CREATE INDEX audit_events_org_id_idx ON audit_events (org_id, created_at DESC, id DESC);
CREATE INDEX audit_events_project_id_idx ON audit_events (project_id, created_at DESC, id DESC);
CREATE INDEX audit_events_actor_idx ON audit_events (actor_user_id, created_at DESC, id DESC);
CREATE INDEX audit_events_created_at_idx ON audit_events (created_at DESC, id DESC);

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

-- Daily ingest usage per project (UTC days), flushed from in-memory counters. Counters are added to, never replaced.
CREATE TABLE project_usage (
	project_id      uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	day             date NOT NULL,
	events          bigint NOT NULL DEFAULT 0,           -- events accepted
	raw_bytes       bigint NOT NULL DEFAULT 0,           -- decompressed request body bytes
	batches         bigint NOT NULL DEFAULT 0,           -- authenticated ingest requests
	rejected_events bigint NOT NULL DEFAULT 0,           -- events refused by validation
	PRIMARY KEY (project_id, day)
);
