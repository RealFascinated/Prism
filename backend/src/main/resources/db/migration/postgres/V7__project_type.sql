ALTER TABLE projects ADD COLUMN type text NOT NULL DEFAULT 'generic';
ALTER TABLE projects ADD CONSTRAINT projects_type_check
	CHECK (type ~ '^[a-z0-9]+(-[a-z0-9]+)*$' AND char_length(type) <= 48);
