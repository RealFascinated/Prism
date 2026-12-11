-- Builds the received_at index for parts written before it existed.
ALTER TABLE events MATERIALIZE INDEX IF EXISTS received_at_minmax;
