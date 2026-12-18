-- The unique (dashboard_id, revision_number) index serves newest-first history reads by a backward scan.
DROP INDEX IF EXISTS dashboard_revisions_dashboard_idx;
