ALTER TABLE minecraft_servers ADD COLUMN position integer;

UPDATE minecraft_servers AS server
SET position = ranked.position
FROM (
	SELECT project_id, id, row_number() OVER (PARTITION BY project_id ORDER BY name, id) - 1 AS position
	FROM minecraft_servers
) AS ranked
WHERE server.project_id = ranked.project_id AND server.id = ranked.id;

ALTER TABLE minecraft_servers ALTER COLUMN position SET NOT NULL;
