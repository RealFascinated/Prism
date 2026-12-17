-- The revision the publish transaction last made visible. A reader pins it for a whole query and sees only session rows written at or below it.
ALTER TABLE actor_kinds ADD COLUMN published_revision BIGINT NOT NULL DEFAULT 0;
