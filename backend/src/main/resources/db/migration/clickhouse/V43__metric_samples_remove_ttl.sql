-- Metric data is kept forever: the table no longer expires rows.
ALTER TABLE metric_samples REMOVE TTL;
