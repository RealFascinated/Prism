-- Removes the retired actor trait snapshots from the actor receipts, so they no longer schedule actor replays.
DELETE FROM actor_receipts WHERE event_name = 'prism.actor_traits' SETTINGS lightweight_deletes_sync = 2
