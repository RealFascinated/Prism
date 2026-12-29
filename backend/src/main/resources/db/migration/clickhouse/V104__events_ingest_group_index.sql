-- Builds the ingest_group index for those parts, so that reading the newest groups skips them.
ALTER TABLE events MATERIALIZE INDEX ingest_group_minmax;
