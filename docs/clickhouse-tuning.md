# ClickHouse server tuning

Config files that cut idle and load CPU of the ClickHouse container. They live in `docker/clickhouse/` and are mounted by the dev, bench and seed compose files. To use them on another ClickHouse (for example Coolify), mount each file read-only at the same path under `/etc/clickhouse-server/` (`config.d/` or `users.d/`) and restart ClickHouse.

Measured on a 16-thread machine with the bench stack (idle: 3 minute samples of container CPU; load: `mixed` scenario, 120 s at 200 req/s, data reseeded before each run, A/B/B/A order):

| Step | File(s) | Idle CPU (s per 180 s) |
| --- | --- | --- |
| baseline | none | 10.7 |
| 1 system logs | `config.d/10-system-logs.xml` | 4.6 |
| 3 async metrics, processors profile | `config.d/30-async-metrics.xml`, `users.d/30-processors-profile.xml` | 3.2 |
| 4 pools | `config.d/40-pools.xml`, `users.d/40-threads.xml` | 1.6 |
| 5 memory | `config.d/50-memory.xml` | 1.6 |

Under load all steps together used about 14% less ClickHouse CPU (134 s against 154 s) with the same latency and no errors. The compose files also set `mem_limit: 8g`; set a limit on your container too so ClickHouse sizes its memory from it.

Old system log tables keep their old definition (no TTL) after the restart. Drop each one once and ClickHouse recreates the kept ones with the TTL: `DROP TABLE system.query_log SYNC` (likewise `part_log`, `query_views_log`, `asynchronous_insert_log`), and drop the removed ones (`text_log`, `trace_log`, `processors_profile_log`, `asynchronous_metric_log`, `metric_log`, ...) to free their disk.

## `config.d/10-system-logs.xml`

```xml
<clickhouse>
	<text_log remove="1"/>
	<trace_log remove="1"/>
	<processors_profile_log remove="1"/>
	<asynchronous_metric_log remove="1"/>
	<metric_log remove="1"/>
	<query_metric_log remove="1"/>
	<background_schedule_pool_log remove="1"/>
	<error_log remove="1"/>
	<query_thread_log remove="1"/>
	<opentelemetry_span_log remove="1"/>
	<blob_storage_log remove="1"/>
	<backup_log remove="1"/>
	<s3queue_log remove="1"/>
	<aggregated_zookeeper_log remove="1"/>
	<zookeeper_connection_log remove="1"/>
	<delta_lake_metadata_log remove="1"/>
	<iceberg_metadata_log remove="1"/>

	<query_log>
		<ttl>event_date + INTERVAL 7 DAY DELETE</ttl>
	</query_log>
	<part_log>
		<ttl>event_date + INTERVAL 7 DAY DELETE</ttl>
	</part_log>
	<query_views_log>
		<ttl>event_date + INTERVAL 7 DAY DELETE</ttl>
	</query_views_log>
	<asynchronous_insert_log>
		<ttl>event_date + INTERVAL 7 DAY DELETE</ttl>
	</asynchronous_insert_log>
</clickhouse>
```

## `config.d/30-async-metrics.xml`

```xml
<clickhouse>
	<asynchronous_metrics_update_period_s>10</asynchronous_metrics_update_period_s>
</clickhouse>
```

## `config.d/40-pools.xml`

```xml
<clickhouse>
	<background_pool_size>8</background_pool_size>
	<background_schedule_pool_size>128</background_schedule_pool_size>
	<async_insert_threads>4</async_insert_threads>
	<max_concurrent_queries>100</max_concurrent_queries>
	<merge_tree>
		<number_of_free_entries_in_pool_to_execute_mutation>8</number_of_free_entries_in_pool_to_execute_mutation>
		<number_of_free_entries_in_pool_to_execute_optimize_entire_partition>8</number_of_free_entries_in_pool_to_execute_optimize_entire_partition>
	</merge_tree>
</clickhouse>
```

## `config.d/50-memory.xml`

```xml
<clickhouse>
	<mark_cache_size>1073741824</mark_cache_size>
	<primary_index_cache_size>268435456</primary_index_cache_size>
	<index_mark_cache_size>268435456</index_mark_cache_size>
	<max_server_memory_usage_to_ram_ratio>0.75</max_server_memory_usage_to_ram_ratio>
</clickhouse>
```

## `users.d/30-processors-profile.xml`

```xml
<clickhouse>
	<profiles>
		<default>
			<log_processors_profiles>0</log_processors_profiles>
		</default>
	</profiles>
</clickhouse>
```

## `users.d/40-threads.xml`

```xml
<clickhouse>
	<profiles>
		<default>
			<max_threads>8</max_threads>
		</default>
	</profiles>
</clickhouse>
```
