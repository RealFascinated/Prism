ALTER TABLE events ADD COLUMN IF NOT EXISTS top_level_property_count UInt32
MATERIALIZED length(arrayDistinct(arrayMap(path -> splitByChar('.', path)[1], JSONAllPaths(properties))));
