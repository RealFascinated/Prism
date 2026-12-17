-- Servers registered to a project: backends and proxies. A backend linked to a proxy stores the proxy and the name the
-- proxy uses for it, so proxy events can be attributed to the registered server.
CREATE TABLE servers (
	project_id uuid NOT NULL REFERENCES projects (id) ON DELETE CASCADE,
	id uuid NOT NULL,
	name text NOT NULL,
	software text NOT NULL,
	plugin_version text NOT NULL,
	game_version text,
	first_seen timestamptz NOT NULL,
	last_seen timestamptz NOT NULL,
	archived_at timestamptz,
	revision bigint NOT NULL DEFAULT 1,
	proxy_id uuid,
	proxy_backend text,
	PRIMARY KEY (project_id, id),
	CONSTRAINT servers_name_check CHECK (char_length(name) BETWEEN 1 AND 64),
	CONSTRAINT servers_revision_check CHECK (revision >= 1),
	CONSTRAINT servers_proxy_link_check CHECK ((proxy_id IS NULL) = (proxy_backend IS NULL)),
	CONSTRAINT servers_proxy_backend_check CHECK (proxy_backend IS NULL OR char_length(proxy_backend) BETWEEN 1 AND 64),
	CONSTRAINT servers_project_id_proxy_id_proxy_backend_key UNIQUE (project_id, proxy_id, proxy_backend)
);

CREATE INDEX servers_project_id_proxy_backend_idx ON servers (project_id, proxy_backend) WHERE proxy_backend IS NOT NULL;
