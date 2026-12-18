-- Removes the retired actor trait snapshots from the event log; they now live in Postgres actor_traits.
DELETE FROM events WHERE event_name = 'prism.actor_traits' SETTINGS lightweight_deletes_sync = 2
