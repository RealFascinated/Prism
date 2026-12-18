-- State of the one-time rebuild of the ClickHouse events table. A single row: the phase the rebuild is in, how far the copy has got, and the ingest pause that holds writes still while the new table is swapped in.
CREATE TABLE events_rebuild (
	id             smallint PRIMARY KEY CHECK (id = 1),
	phase          text NOT NULL CHECK (phase IN ('PENDING', 'COPYING', 'PAUSING', 'SWITCHING', 'VERIFYING', 'VERIFY_FAILED', 'DONE')),
	copied_until   timestamptz,
	slice_open     boolean NOT NULL DEFAULT false,
	ingest_paused  boolean NOT NULL DEFAULT false,
	paused_at      timestamptz,
	switch_step    integer NOT NULL DEFAULT 0,
	switched_at    timestamptz,
	updated_at     timestamptz NOT NULL DEFAULT now()
);

INSERT INTO events_rebuild (id, phase) VALUES (1, 'PENDING');
