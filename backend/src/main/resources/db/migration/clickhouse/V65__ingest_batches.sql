-- Which tables already hold each ingest batch (one bit per table), so a retried batch is stored once however its requests were grouped and whichever table generation took the first attempt. A row stays for a day, the longest a client is expected to retry.
CREATE TABLE IF NOT EXISTS ingest_batches
(
	batch_key    UInt128,
	tables       UInt8,
	committed_at DateTime DEFAULT now() CODEC(Delta(4), ZSTD(1))
)
ENGINE = MergeTree
PARTITION BY toStartOfHour(committed_at)
ORDER BY batch_key
TTL committed_at + toIntervalDay(1)
SETTINGS ttl_only_drop_parts = 1
