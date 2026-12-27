-- A server without a proxy sends network.join for its own joins, so the network stream must not read the direct layer.
-- The change is staged like a rules edit, so each kind's sessions rebuild under it.
UPDATE actor_kinds
SET pending_rules = jsonb_set(COALESCE(pending_rules, rules), '{streams}', (
	SELECT jsonb_agg(CASE WHEN stream.value ->> 'id' = 'network'
		THEN jsonb_set(stream.value, '{layers}', (stream.value -> 'layers') - 'direct')
		ELSE stream.value END ORDER BY stream.position)
	FROM jsonb_array_elements(COALESCE(pending_rules, rules) -> 'streams') WITH ORDINALITY AS stream(value, position)
)), revision = revision + 1
WHERE jsonb_path_exists(COALESCE(pending_rules, rules), '$.streams[*] ? (@.id == "network" && @.layers[*] == "direct")');
