-- Removes the retired actor trait snapshots from the events_hourly rollup, which is not cleaned by deleting from events.
DELETE FROM events_hourly WHERE event_name = 'prism.actor_traits' SETTINGS lightweight_deletes_sync = 2
