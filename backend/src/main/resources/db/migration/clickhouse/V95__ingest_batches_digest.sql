-- What the batch held, so a batch ID that comes back with other data is told apart from a retry. 0 means the batch was stored before this column.
ALTER TABLE ingest_batches ADD COLUMN IF NOT EXISTS digest Int64 DEFAULT 0;
