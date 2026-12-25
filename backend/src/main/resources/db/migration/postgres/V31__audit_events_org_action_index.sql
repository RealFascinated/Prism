-- Audit category filters match action by prefix within one org. text_pattern_ops lets a btree serve
-- LIKE 'prefix%' under any collation; without it the planner walks the whole org history.
CREATE INDEX audit_events_org_action_idx ON audit_events (org_id, action text_pattern_ops, created_at DESC, id DESC);
