-- Metric data is kept forever: the table no longer expires rows.
ALTER TABLE metric_series REMOVE TTL;
