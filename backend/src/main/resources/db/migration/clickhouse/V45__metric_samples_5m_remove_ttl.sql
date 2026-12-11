-- Metric data is kept forever: the table no longer expires rows.
ALTER TABLE metric_samples_5m REMOVE TTL;
