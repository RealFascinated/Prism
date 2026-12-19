-- Releases the gauge registration of minecraft.mspt so the plugin's histogram of the same name can register; the gauge data is deleted from ClickHouse in the same release.
DELETE FROM metric_kinds WHERE metric = 'minecraft.mspt' AND kind = 'gauge';
