ALTER TABLE actor_kinds ADD COLUMN activity_install_pending boolean NOT NULL DEFAULT false;
ALTER TABLE actor_kinds ALTER COLUMN activity_install_pending SET DEFAULT true;
