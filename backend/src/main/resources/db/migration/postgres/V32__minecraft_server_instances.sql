-- Each running plugin process picks a random instance ID. An older instance that registers again after a newer one took
-- over shows that two installations share one server ID; a restart never brings an old instance ID back.
ALTER TABLE minecraft_servers ADD COLUMN instance_id uuid;
ALTER TABLE minecraft_servers ADD COLUMN superseded_instance_ids uuid[] NOT NULL DEFAULT '{}';
