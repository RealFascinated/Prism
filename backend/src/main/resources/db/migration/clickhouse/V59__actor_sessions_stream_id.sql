-- The lifecycle stream each session came from, which tells a proxy session from a backend visit. Rows written before this column existed keep the empty default, which reads as an unknown source until the kind is rebuilt.
ALTER TABLE actor_sessions ADD COLUMN IF NOT EXISTS stream_id LowCardinality(String) DEFAULT '' AFTER actor_id;
