-- Stops feeding metric_samples_1h straight from metric_samples; it is fed from the finer rollup instead.
DROP VIEW IF EXISTS metric_samples_1h_mv
;
