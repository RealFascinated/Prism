-- The session build finds changed actors in events itself, so nothing reads the receipts any more. The view goes first, because an insert into events fails while a view writes to a missing table.
DROP VIEW IF EXISTS actor_receipts_mv SYNC
