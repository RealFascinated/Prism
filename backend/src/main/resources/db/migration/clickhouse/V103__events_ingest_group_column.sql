-- Stores group 0 in the parts written before the column existed, because an index is only built from a stored column.
ALTER TABLE events MATERIALIZE COLUMN ingest_group;
