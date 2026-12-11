-- A replayed insert is dropped by metric_samples and metric_buckets, but the views still forward it, so the rollup must
-- drop it too or its sums double. The window matches the raw tables so a replay is dropped everywhere or nowhere.
ALTER TABLE metric_samples_5m MODIFY SETTING non_replicated_deduplication_window = 1000000;
