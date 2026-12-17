-- Replaces the game-specific PLATFORM format with the generic ENUM format. Stored acquisition dimensions that declared
-- PLATFORM become ENUM with the values the Minecraft pack declares, for both the published and the pending rules.
UPDATE actor_kinds
SET rules = jsonb_set(rules, '{acquisition}', (
	SELECT jsonb_agg(CASE WHEN dimension.value ->> 'format' = 'PLATFORM'
		THEN (dimension.value - 'format') || '{"format":"ENUM","values":["java","bedrock"]}'::jsonb
		ELSE dimension.value END ORDER BY dimension.position)
	FROM jsonb_array_elements(rules -> 'acquisition') WITH ORDINALITY AS dimension(value, position)
))
WHERE jsonb_typeof(rules -> 'acquisition') = 'array'
	AND EXISTS (SELECT 1 FROM jsonb_array_elements(rules -> 'acquisition') AS dimension(value)
		WHERE dimension.value ->> 'format' = 'PLATFORM');

UPDATE actor_kinds
SET pending_rules = jsonb_set(pending_rules, '{acquisition}', (
	SELECT jsonb_agg(CASE WHEN dimension.value ->> 'format' = 'PLATFORM'
		THEN (dimension.value - 'format') || '{"format":"ENUM","values":["java","bedrock"]}'::jsonb
		ELSE dimension.value END ORDER BY dimension.position)
	FROM jsonb_array_elements(pending_rules -> 'acquisition') WITH ORDINALITY AS dimension(value, position)
))
WHERE jsonb_typeof(pending_rules -> 'acquisition') = 'array'
	AND EXISTS (SELECT 1 FROM jsonb_array_elements(pending_rules -> 'acquisition') AS dimension(value)
		WHERE dimension.value ->> 'format' = 'PLATFORM');
