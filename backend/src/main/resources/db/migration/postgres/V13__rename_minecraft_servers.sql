-- Renames the server registry to its game-prefixed table name. Rows, proxy links and indexes move with the table; the
-- constraints and the index are renamed to the same prefix so every name a game table owns is recognisable.
ALTER TABLE servers RENAME TO minecraft_servers;

ALTER TABLE minecraft_servers RENAME CONSTRAINT servers_pkey TO minecraft_servers_pkey;
ALTER TABLE minecraft_servers RENAME CONSTRAINT servers_project_id_fkey TO minecraft_servers_project_id_fkey;
ALTER TABLE minecraft_servers RENAME CONSTRAINT servers_name_check TO minecraft_servers_name_check;
ALTER TABLE minecraft_servers RENAME CONSTRAINT servers_revision_check TO minecraft_servers_revision_check;
ALTER TABLE minecraft_servers RENAME CONSTRAINT servers_proxy_link_check TO minecraft_servers_proxy_link_check;
ALTER TABLE minecraft_servers RENAME CONSTRAINT servers_proxy_backend_check TO minecraft_servers_proxy_backend_check;
ALTER TABLE minecraft_servers RENAME CONSTRAINT servers_project_id_proxy_id_proxy_backend_key
	TO minecraft_servers_project_id_proxy_id_proxy_backend_key;

ALTER INDEX servers_project_id_proxy_backend_idx RENAME TO minecraft_servers_project_id_proxy_backend_idx;
