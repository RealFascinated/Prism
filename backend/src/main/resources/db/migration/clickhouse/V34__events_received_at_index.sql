-- Lets the registry scan skip granules whose events were all received before its resume point.
ALTER TABLE events ADD INDEX IF NOT EXISTS received_at_minmax received_at TYPE minmax GRANULARITY 1;
