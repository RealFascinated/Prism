# Tiered ClickHouse storage (optional)

By default all events stay on the ClickHouse server's local disk. If the disk is filling up, you can keep recent events on local disk and move older ones to S3, with a local cache for reads. It is off unless you set `CLICKHOUSE_STORAGE_POLICY`.

The S3 disk, the cache and the policy are defined in the ClickHouse server config, which you provide. Prism only switches the raw `events` table to the policy you name. The `events_hourly` rollup, usage and all other tables stay on local disk.

## 1. ClickHouse server config

Put this in a file such as `/etc/clickhouse-server/config.d/tiered-storage.xml` and restart ClickHouse. Replace the placeholders.

```xml
<clickhouse>
	<storage_configuration>
		<disks>
			<s3>
				<type>s3</type>
				<endpoint>https://<bucket>.s3.<region>.amazonaws.com/prism/</endpoint>
				<access_key_id from_env="CLICKHOUSE_S3_ACCESS_KEY"/>
				<secret_access_key from_env="CLICKHOUSE_S3_SECRET_KEY"/>
			</s3>
			<s3_cached>
				<type>cache</type>
				<disk>s3</disk>
				<path>/var/lib/clickhouse/disks/s3_cache/</path>
				<max_size>50Gi</max_size>
				<cache_policy>SLRU</cache_policy>
			</s3_cached>
		</disks>
		<policies>
			<prism_tiered>
				<volumes>
					<default>
						<disk>default</disk>
					</default>
					<cold>
						<disk>s3_cached</disk>
					</cold>
				</volumes>
				<move_factor>0.2</move_factor>
			</prism_tiered>
		</policies>
	</storage_configuration>
</clickhouse>
```

- The first volume must be named `default`, the name of the built-in volume. ClickHouse refuses to switch an existing table to a policy without it.
- `move_factor` 0.2 starts moving parts to S3 when free space on the local disk drops under 20%.
- Keep credentials out of the file and out of git: use `from_env` as above, or mount a secret file and include it with `include_from`.
- Optional: to also move events by age, add a rule to the policy-using table, for example `TTL timestamp + INTERVAL 90 DAY TO VOLUME 'cold'`. Prism does not set this for you.

## 2. Enable

1. Set `CLICKHOUSE_STORAGE_POLICY=prism_tiered` (the policy name from your config).
2. Restart Prism.

On startup Prism checks that the policy exists and switches the `events` table. If the policy is missing or ClickHouse refuses it, Prism does not start and the message names the policy. Starting again with the table already switched does nothing.

## Sizing the cache

Size `max_size` for the data your dashboards read most, usually the last weeks of events that have already moved to S3. A cache that is too small means repeated S3 reads; it needs free local disk on top of the hot data.

## Storage panels

With a policy set, the Prism metrics dashboard gets a "Tiered storage" row at the bottom. Without a policy the row is not there and the extra figures are not collected.

- **Local free space**: share of the local disk that is free; turns red under 20%.
- **Cache size**, **Moves running**, **Move tasks**: the local cache, and parts being moved to S3 now.
- **Data per disk**, **Parts per disk**: size and part count of the events table on each disk.
- **Reads from cache**, **Reads from S3**: bytes read from the cache against bytes read from S3. A high share from S3 means the cache is too small.
- **S3 reads**, **S3 writes**, **S3 read errors**, **S3 write errors**: S3 requests and failures per interval. Errors should stay at zero.

## Risks

- If moves fall behind ingest, the local disk can still fill up. Watch free space and keep `move_factor` high enough.
- The first read of cold data is slower than local reads.
- Merges and moves send requests to S3, which adds cost.

## Turning it off

Clearing the setting does not move anything back, and ClickHouse will not switch the table to a policy that has no S3 disk while parts are still on S3. First move every part to local disk, then switch the policy:

1. Make sure the local disk has room for all the data.
2. List where parts are: `SELECT partition, disk_name FROM system.parts WHERE table = 'events' AND active`.
3. For each partition on S3: `ALTER TABLE events MOVE PARTITION '<partition>' TO DISK 'default'`.
4. Check that no active part is left on S3, then run `ALTER TABLE events MODIFY SETTING storage_policy = 'default'`.
5. Clear `CLICKHOUSE_STORAGE_POLICY` and restart Prism.
