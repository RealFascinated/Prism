-- Stops feeding metric_buckets_1d straight from metric_buckets; it is fed from the finer rollup instead.
DROP VIEW IF EXISTS metric_buckets_1d_mv
;
