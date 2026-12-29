-- Lets ingest send the number of properties of an event, which it knows, instead of having every insert count them again.
ALTER TABLE events MODIFY COLUMN top_level_property_count UInt32
	DEFAULT length(arrayDistinct(arrayMap(path -> splitByChar('.', path)[1], JSONAllPaths(properties))));
