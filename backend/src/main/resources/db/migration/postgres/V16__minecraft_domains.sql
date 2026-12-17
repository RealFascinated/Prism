-- Metadata for join domains: an editable display name and notes per host. The host is the acquisition key from the
-- network join; the row never changes what is counted, it only labels the host on pages and in query results.
CREATE TABLE minecraft_domains (
	id uuid PRIMARY KEY DEFAULT uuidv7(),
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	revision bigint NOT NULL DEFAULT 1,
	updated_at timestamptz NOT NULL,
	host text NOT NULL,
	display_name text,
	notes text,
	CONSTRAINT minecraft_domains_project_id_host_key UNIQUE (project_id, host),
	CONSTRAINT minecraft_domains_revision_check CHECK (revision >= 1),
	CONSTRAINT minecraft_domains_host_check CHECK (char_length(host) BETWEEN 1 AND 253),
	CONSTRAINT minecraft_domains_display_name_check CHECK (display_name IS NULL OR char_length(display_name) BETWEEN 1 AND 64),
	CONSTRAINT minecraft_domains_notes_check CHECK (notes IS NULL OR char_length(notes) BETWEEN 1 AND 2000)
);

CREATE INDEX minecraft_domains_project_id_idx ON minecraft_domains (project_id);
