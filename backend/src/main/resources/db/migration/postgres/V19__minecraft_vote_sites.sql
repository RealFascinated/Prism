-- Vote sites: the vote listings whose votes a Minecraft project accepts. Each site has one reporter, the server whose
-- vote plugin forwards its votes, so a vote a second server forwards cannot be counted twice. A reporter that is removed
-- clears its sites through the server deletion, so no site points at a server that no longer exists.
CREATE TABLE minecraft_vote_sites (
	id uuid PRIMARY KEY DEFAULT uuidv7(),
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	revision bigint NOT NULL DEFAULT 1,
	updated_at timestamptz NOT NULL,
	site text NOT NULL,
	name text NOT NULL,
	enabled boolean NOT NULL,
	reporter_id uuid,
	CONSTRAINT minecraft_vote_sites_project_id_site_key UNIQUE (project_id, site),
	CONSTRAINT minecraft_vote_sites_revision_check CHECK (revision >= 1),
	CONSTRAINT minecraft_vote_sites_site_check CHECK (char_length(site) BETWEEN 1 AND 64),
	CONSTRAINT minecraft_vote_sites_name_check CHECK (char_length(name) BETWEEN 1 AND 64),
	CONSTRAINT minecraft_vote_sites_reporter_id_fkey FOREIGN KEY (project_id, reporter_id)
		REFERENCES minecraft_servers (project_id, id)
);

CREATE INDEX minecraft_vote_sites_project_id_reporter_id_idx ON minecraft_vote_sites (project_id, reporter_id);
