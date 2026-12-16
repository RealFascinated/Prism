-- Each stored lifecycle stream gains the keys the event validator reads: the server names, the rejoin grace and its
-- bound, and the activity window of backend reports. Rules stored before this change were all copied from the
-- Minecraft preset, so they receive exactly the values that the validator used to hard-code.
UPDATE actor_kinds
SET rules = jsonb_set(rules, '{streams}', (
	SELECT jsonb_agg(stream || jsonb_build_object('keys', jsonb_build_object(
		'toServer', 'to_server',
		'fromServer', 'from_server',
		'maxNameLength', 64,
		'rejoinGrace', 'rejoin_grace_ms',
		'maxRejoinGraceMillis', 300000,
		'activityWindow', CASE WHEN stream ->> 'id' = 'BACKEND'
			THEN jsonb_build_object('activeKey', 'active_ms', 'windowKey', 'window_ms', 'maxWindowMillis', 300000)
			ELSE 'null'::jsonb END)))
	FROM jsonb_array_elements(rules -> 'streams') AS stream
))
WHERE jsonb_typeof(rules -> 'streams') = 'array' AND jsonb_array_length(rules -> 'streams') > 0;

UPDATE actor_kinds
SET pending_rules = jsonb_set(pending_rules, '{streams}', (
	SELECT jsonb_agg(stream || jsonb_build_object('keys', jsonb_build_object(
		'toServer', 'to_server',
		'fromServer', 'from_server',
		'maxNameLength', 64,
		'rejoinGrace', 'rejoin_grace_ms',
		'maxRejoinGraceMillis', 300000,
		'activityWindow', CASE WHEN stream ->> 'id' = 'BACKEND'
			THEN jsonb_build_object('activeKey', 'active_ms', 'windowKey', 'window_ms', 'maxWindowMillis', 300000)
			ELSE 'null'::jsonb END)))
	FROM jsonb_array_elements(pending_rules -> 'streams') AS stream
))
WHERE pending_rules IS NOT NULL
	AND jsonb_typeof(pending_rules -> 'streams') = 'array' AND jsonb_array_length(pending_rules -> 'streams') > 0;
