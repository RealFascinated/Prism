-- A removed vote site stays as a tombstone so later votes cannot add it again. A project that removes a site no
-- longer lists or accepts it, and an owner can add the same site back explicitly.
ALTER TABLE minecraft_vote_sites ADD COLUMN removed_at timestamptz;
