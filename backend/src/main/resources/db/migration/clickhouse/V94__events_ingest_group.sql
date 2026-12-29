-- The ingest group that stored the row, a number that only grows. Readers and the actor engine use it to name exactly the rows they include. Rows from before the column read as group 0.
ALTER TABLE events ADD COLUMN IF NOT EXISTS ingest_group UInt64 DEFAULT 0 CODEC(Delta(8), ZSTD(1)), ADD INDEX IF NOT EXISTS ingest_group_minmax ingest_group TYPE minmax GRANULARITY 1;
