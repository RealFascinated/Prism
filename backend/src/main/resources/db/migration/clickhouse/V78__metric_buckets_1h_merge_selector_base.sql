-- Fewer, larger merges: a higher merge_selector_base lets small parts pile up longer, so each tiny insert no longer rewrites the hot partition.
ALTER TABLE metric_buckets_1h MODIFY SETTING merge_selector_base = 12;
