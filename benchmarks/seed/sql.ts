/**
 * Generates `{count}` events inside ClickHouse. Every random column hashes the row number with `{salt}` plus a
 * column-specific offset, so a load is reproducible per salt. Skews: event names (exponent 2.2), actors (3) and
 * accounts (2) are power-law, so a few values dominate like in real traffic. `properties` mixes low cardinality (env,
 * region), mid (node_id) and high (account_name, request_id); `coupon` is sparse and dropped when null.
 */
export const INSERT_SYNTHETIC_EVENTS = `
INSERT INTO events (project_id, event_name, timestamp, value, actor_kind, actor_id, retention_days, properties)
SELECT
	{projectId:UUID},
	{eventNames:Array(String)}[1 + event_index],
	toDateTime64(now64(3) - toIntervalMillisecond(toUInt64(u_time * {spanDays:UInt32} * 86400000)), 3, 'UTC'),
	if(event_index % 3 = 0, NULL, round(-log(1 - u_value) * (10 + event_index * 5), 3)),
	if(u_anonymous < 0.03, 'generic', 'actor'),
	if(u_anonymous < 0.03, '', concat('u_', toString(toUInt64(floor(pow(u_actor, 3) * {actorCount:UInt64}))))),
	{retentionDays:UInt16},
	CAST(toJSONString(CAST(tuple(
		{environments:Array(String)}[1 + toUInt8(floor(pow(u_environment, 3) * length({environments:Array(String)})))],
		{regions:Array(String)}[1 + toUInt8(floor(pow(u_region, 1.5) * length({regions:Array(String)})))],
		{platforms:Array(String)}[1 + toUInt8(floor(u_platform * length({platforms:Array(String)})))],
		concat('1.', toString(toUInt8(floor(sqrt(u_version) * 20))), '.0'),
		{countries:Array(String)}[1 + toUInt8(floor(pow(u_country, 2) * length({countries:Array(String)})))],
		concat('node-', toString(toUInt16(floor(pow(u_server, 1.3) * 500)))),
		concat('account_', toString(toUInt64(floor(pow(u_account, 2) * {accountCount:UInt64})))),
		lower(hex(cityHash64(n, {salt:UInt64} + 13))),
		toUInt8(floor(u_level * 100)),
		toUInt32(-log(1 - u_duration) * 250),
		u_success < 0.97,
		if(u_coupon < 0.1, concat('SAVE', toString(toUInt8(floor(u_coupon_code * 20)))), NULL)
	), 'Tuple(env String, region String, platform String, version String, country String, node_id String,
		account_name String, request_id String, level UInt8, duration_ms UInt32, success Bool, coupon Nullable(String))'
	) AS String) AS JSON(max_dynamic_paths = 256, max_dynamic_types = 8))
FROM (
	SELECT
		n,
		cityHash64(n, {salt:UInt64} + 1) / 18446744073709551616. AS u_event,
		cityHash64(n, {salt:UInt64} + 2) / 18446744073709551616. AS u_time,
		cityHash64(n, {salt:UInt64} + 3) / 18446744073709551616. AS u_value,
		cityHash64(n, {salt:UInt64} + 4) / 18446744073709551616. AS u_anonymous,
		cityHash64(n, {salt:UInt64} + 5) / 18446744073709551616. AS u_actor,
		cityHash64(n, {salt:UInt64} + 6) / 18446744073709551616. AS u_environment,
		cityHash64(n, {salt:UInt64} + 7) / 18446744073709551616. AS u_region,
		cityHash64(n, {salt:UInt64} + 8) / 18446744073709551616. AS u_platform,
		cityHash64(n, {salt:UInt64} + 9) / 18446744073709551616. AS u_version,
		cityHash64(n, {salt:UInt64} + 10) / 18446744073709551616. AS u_country,
		cityHash64(n, {salt:UInt64} + 11) / 18446744073709551616. AS u_server,
		cityHash64(n, {salt:UInt64} + 12) / 18446744073709551616. AS u_account,
		cityHash64(n, {salt:UInt64} + 14) / 18446744073709551616. AS u_level,
		cityHash64(n, {salt:UInt64} + 15) / 18446744073709551616. AS u_duration,
		cityHash64(n, {salt:UInt64} + 16) / 18446744073709551616. AS u_success,
		cityHash64(n, {salt:UInt64} + 17) / 18446744073709551616. AS u_coupon,
		cityHash64(n, {salt:UInt64} + 18) / 18446744073709551616. AS u_coupon_code,
		toUInt8(floor(pow(u_event, 2.2) * length({eventNames:Array(String)}))) AS event_index
	FROM (SELECT number + {offset:UInt64} AS n FROM numbers({count:UInt64}))
)`;

export const DELETE_PROJECT_EVENTS = "ALTER TABLE events DELETE WHERE project_id = {projectId:UUID}";
export const DELETE_PROJECT_ROLLUP = "ALTER TABLE events_hourly DELETE WHERE project_id = {projectId:UUID}";
export const COUNT_PROJECT_EVENTS = "SELECT count() AS total FROM events WHERE project_id = {projectId:UUID}";
export const SUM_PROJECT_ROLLUP = "SELECT sum(event_count) AS total FROM events_hourly WHERE project_id = {projectId:UUID}";
