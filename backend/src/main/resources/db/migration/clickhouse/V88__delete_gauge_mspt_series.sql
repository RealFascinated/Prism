-- Removes the gauge-registered minecraft.mspt series so the plugin's histogram of the same name can register. Runs after every point table is cleaned.
DELETE FROM metric_series WHERE metric = 'minecraft.mspt' AND kind = 'gauge' SETTINGS lightweight_deletes_sync = 2
