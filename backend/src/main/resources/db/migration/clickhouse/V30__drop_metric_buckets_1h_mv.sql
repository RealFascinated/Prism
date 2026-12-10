-- Stops feeding metric_buckets_1h straight from metric_buckets; it is fed from the finer rollup instead.
DROP VIEW IF EXISTS metric_buckets_1h_mv
;
