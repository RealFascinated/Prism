-- Deletion of a server's raw events and metrics. A deleting or deleted server is a tombstone: its ID is refused by
-- ingest and registration for good, and the row keeps its name and versions after its data is gone. The job's
-- progress lives on the row so a restarted job resumes at the stage and unit it stopped at.
ALTER TABLE minecraft_servers
	ADD COLUMN deletion_state text NOT NULL DEFAULT 'ACTIVE',
	ADD COLUMN deletion_stage text,
	ADD COLUMN deletion_requested_at timestamptz,
	ADD COLUMN completed_units integer NOT NULL DEFAULT 0,
	ADD COLUMN total_units integer NOT NULL DEFAULT 0,
	ADD COLUMN last_error_code text,
	ADD COLUMN deletion_job_id uuid,
	ADD COLUMN deleted_at timestamptz,
	ADD CONSTRAINT minecraft_servers_deletion_state_check CHECK (deletion_state IN ('ACTIVE', 'DELETING', 'DELETED')),
	ADD CONSTRAINT minecraft_servers_deletion_stage_check CHECK (deletion_stage IN ('DRAINING_INGEST', 'DELETING_EVENTS',
		'DELETING_METRICS', 'DELETING_SERIES')),
	ADD CONSTRAINT minecraft_servers_deletion_progress_check CHECK (completed_units >= 0 AND total_units >= 0
		AND completed_units <= total_units),
	ADD CONSTRAINT minecraft_servers_deletion_job_check CHECK (deletion_state = 'ACTIVE' OR (deletion_job_id IS NOT NULL
		AND deletion_requested_at IS NOT NULL)),
	ADD CONSTRAINT minecraft_servers_deleted_at_check CHECK ((deletion_state = 'DELETED') = (deleted_at IS NOT NULL));
