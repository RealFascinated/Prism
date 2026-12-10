-- Stops feeding metric_samples_1d straight from metric_samples; it is fed from the finer rollup instead.
DROP VIEW IF EXISTS metric_samples_1d_mv
;
