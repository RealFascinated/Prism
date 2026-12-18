-- Removes the retired actor trait snapshots from the per-day actor rollup; nothing rebuilds these rows later.
DELETE FROM actor_day WHERE event_name = 'prism.actor_traits' SETTINGS lightweight_deletes_sync = 2
