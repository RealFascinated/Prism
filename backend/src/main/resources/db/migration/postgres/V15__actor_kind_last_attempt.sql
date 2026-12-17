-- When the build last attempted each kind, whether or not it published. Kinds are picked least recently attempted first,
-- so a kind that stays quiet, and so never advances built_at, still rotates out of the front of the queue.
ALTER TABLE actor_kinds ADD COLUMN last_attempted_at timestamptz;
