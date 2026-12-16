-- The actor kind of each event. Rows written before this column existed keep the default; their actor_id is empty, so they stay unattributed.
ALTER TABLE events ADD COLUMN IF NOT EXISTS actor_kind LowCardinality(String) DEFAULT 'generic' AFTER actor_id;
