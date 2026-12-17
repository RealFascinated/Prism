-- Rewrites stored lifecycle rules to the neutral shape the packs now declare: a stream slug, the layers the stream reads,
-- the partition-move flag and the renamed keys. Rules stored before this change were copied from the Minecraft preset,
-- so each stream receives the layers, flag and key names that preset declares.
UPDATE actor_kinds
SET rules = jsonb_set(rules, '{streams}', (
	SELECT jsonb_agg((stream.value - 'id' - 'keys') || jsonb_build_object(
		'id', lower(stream.value ->> 'id'),
		'movesPartition', (stream.value ->> 'id') = 'NETWORK',
		'layers', CASE WHEN (stream.value ->> 'id') = 'BACKEND' THEN '["backend"]'::jsonb ELSE '["proxy","direct"]'::jsonb END,
		'keys', jsonb_build_object(
			'partitionTo', stream.value #> '{keys,toServer}',
			'partitionFrom', stream.value #> '{keys,fromServer}',
			'maxNameLength', stream.value #> '{keys,maxNameLength}',
			'grace', stream.value #> '{keys,rejoinGrace}',
			'maxGraceMillis', stream.value #> '{keys,maxRejoinGraceMillis}',
			'activity', stream.value #> '{keys,activityWindow}')
	) ORDER BY stream.position)
	FROM jsonb_array_elements(rules -> 'streams') WITH ORDINALITY AS stream(value, position)
))
WHERE jsonb_typeof(rules -> 'streams') = 'array' AND jsonb_array_length(rules -> 'streams') > 0;

UPDATE actor_kinds
SET pending_rules = jsonb_set(pending_rules, '{streams}', (
	SELECT jsonb_agg((stream.value - 'id' - 'keys') || jsonb_build_object(
		'id', lower(stream.value ->> 'id'),
		'movesPartition', (stream.value ->> 'id') = 'NETWORK',
		'layers', CASE WHEN (stream.value ->> 'id') = 'BACKEND' THEN '["backend"]'::jsonb ELSE '["proxy","direct"]'::jsonb END,
		'keys', jsonb_build_object(
			'partitionTo', stream.value #> '{keys,toServer}',
			'partitionFrom', stream.value #> '{keys,fromServer}',
			'maxNameLength', stream.value #> '{keys,maxNameLength}',
			'grace', stream.value #> '{keys,rejoinGrace}',
			'maxGraceMillis', stream.value #> '{keys,maxRejoinGraceMillis}',
			'activity', stream.value #> '{keys,activityWindow}')
	) ORDER BY stream.position)
	FROM jsonb_array_elements(pending_rules -> 'streams') WITH ORDINALITY AS stream(value, position)
))
WHERE pending_rules IS NOT NULL
	AND jsonb_typeof(pending_rules -> 'streams') = 'array' AND jsonb_array_length(pending_rules -> 'streams') > 0;
