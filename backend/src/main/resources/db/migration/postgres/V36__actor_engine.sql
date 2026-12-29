-- Sessions, active days and presence of every actor kind are now kept current by one engine and read from stored documents and tiles. build
-- names the replay everything stored of the kind came from (0 is none yet), generation the documents a reader starts from and
-- recent_generations the changed documents that belong to them. New changes go to the last of those; there is more than one while the
-- others are being merged into the documents. job_generation names what a running rebuild or compaction writes. ingest_cursor is the last
-- ingest group the published revision contains, readable_from the oldest revision that can still be read, floor_day the oldest day that is
-- kept, documents_floor_day the oldest day that was kept when the generation was written, and voided_revisions attempts that may have left rows behind without being committed. routed_names are the names proxies route to
-- partitions, as they were for the build, and routed_partitions the partition of each.
CREATE SEQUENCE actor_generation_ids;

ALTER TABLE actor_kinds
	DROP COLUMN last_attempted_at,
	DROP COLUMN activity_install_pending,
	DROP COLUMN open_actors_initialized,
	ADD COLUMN build bigint NOT NULL DEFAULT 0,
	ADD COLUMN generation bigint NOT NULL DEFAULT 0,
	ADD COLUMN recent_generations bigint[] NOT NULL DEFAULT '{}',
	ADD COLUMN job_generation bigint,
	ADD COLUMN readable_from bigint NOT NULL DEFAULT 0,
	ADD COLUMN floor_day date,
	ADD COLUMN documents_floor_day date,
	ADD COLUMN ingest_cursor bigint NOT NULL DEFAULT 0,
	ADD COLUMN voided_revisions bigint[] NOT NULL DEFAULT '{}',
	ADD COLUMN routed_names text[] NOT NULL DEFAULT '{}',
	ADD COLUMN routed_partitions text[] NOT NULL DEFAULT '{}';

-- Every kind is replayed once from its retained events into the new tables.
UPDATE actor_kinds SET receipt_until = NULL, built_at = NULL;

DROP TABLE actor_open_actors;

-- The scheduled jobs the engine replaces.
DELETE FROM scheduled_tasks WHERE task_name IN ('actor-build', 'actor-day-backfill');

-- The backend that runs the engine. Another one takes over once the lease has expired.
CREATE TABLE actor_engine_lease (
	only_row boolean PRIMARY KEY DEFAULT true CHECK (only_row),
	owner uuid,
	expires_at timestamptz NOT NULL
);

INSERT INTO actor_engine_lease (expires_at) VALUES ('-infinity');

-- Counts over all actors of a place, kept up to date by adding what each change of an actor changes. A tile holds the counts of one stretch
-- of time as pairs of an item and its count, encoded by the backend. family says what is counted, selection of which sessions or days (0
-- all, -1 activity, above 0 a stream), split which actors by where they came from (empty for all), and slot the stretch. A changed tile is
-- stored anew under the revision that changed it, and a reader takes the newest one at or below the revision it reads.
CREATE TABLE actor_tiles (
	build bigint NOT NULL,
	family smallint NOT NULL,
	scope smallint NOT NULL,
	partition_key text COLLATE "C" NOT NULL,
	selection smallint NOT NULL,
	split bytea NOT NULL,
	slot integer NOT NULL,
	revision bigint NOT NULL,
	items bytea NOT NULL,
	PRIMARY KEY (build, family, scope, partition_key, selection, split, slot, revision)
) WITH (autovacuum_vacuum_scale_factor = 0.1, autovacuum_analyze_scale_factor = 0.5);

ALTER TABLE actor_tiles ALTER COLUMN items SET STORAGE EXTERNAL;

-- The active time of every session that can still change, which its row in actor_history leaves out. A row without a value says that the
-- session ended or is gone. Versions are read like those of a tile.
CREATE TABLE actor_live (
	build bigint NOT NULL,
	scope smallint NOT NULL,
	partition_key text COLLATE "C" NOT NULL,
	actor_id text COLLATE "C" NOT NULL,
	started_at bigint NOT NULL,
	revision bigint NOT NULL,
	active bytea,
	PRIMARY KEY (build, scope, partition_key, actor_id, started_at, revision)
) WITH (autovacuum_vacuum_scale_factor = 0.1, autovacuum_analyze_scale_factor = 0.5);
