-- A replayed batch is dropped from `events` by its insert_deduplication_token; the materialized view's block derives its
-- own token from it, so the rollup table needs a deduplication window too, or a replay would double-count the hour.
ALTER TABLE events_hourly MODIFY SETTING non_replicated_deduplication_window = 1000000;
