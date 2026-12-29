-- The commit log of ingest. Every group of requests takes the next number and is stored here with its encoded rows before ClickHouse sees
-- them, and its row is deleted once ClickHouse holds them. A row that stays belongs to a group whose write has not been confirmed; writing
-- it again is harmless, because the rows and the deduplication token are the same. Every number below the oldest row is final.
CREATE TABLE ingest_head (
	only_row boolean PRIMARY KEY DEFAULT true CHECK (only_row),
	last_id bigint NOT NULL
);

INSERT INTO ingest_head (last_id) VALUES (0);

CREATE TABLE ingest_groups (
	id bigint PRIMARY KEY,
	opened_at timestamptz NOT NULL,
	batch_keys uuid[] NOT NULL,
	batch_digests bigint[] NOT NULL,
	row_count integer NOT NULL,
	payload bytea COMPRESSION lz4 NOT NULL
) WITH (autovacuum_vacuum_scale_factor = 0, autovacuum_vacuum_threshold = 200, toast.autovacuum_vacuum_scale_factor = 0,
	toast.autovacuum_vacuum_threshold = 2000);
