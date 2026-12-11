-- Rollup rows outlive the raw samples, and a rollup row without its series has no labels to group or filter by, so the
-- series is kept as long as the hourly rollup. The TTL is re-applied from prism.metrics on startup.
ALTER TABLE metric_series MODIFY TTL last_seen + toIntervalDay(400);
