# Deploying Prism on Coolify

Prism is two services behind one hostname (`https://prism.fascinated.cc`): the web app and the API. The browser only talks to the web hostname; requests under `/api` are routed to the API, so cookies and CSRF stay same-origin.

## API service

### Build settings

| Setting | Value |
| --- | --- |
| Build pack | Dockerfile |
| Base directory | `backend` |
| Dockerfile location | `/Dockerfile` |
| Port exposed | `8080` |
| Health check | built into the image: `GET /actuator/health/liveness` on port 8080 |
| Maximum memory limit (Resource Limits) | `2g`, **required** |

The image is a multi-stage build (Temurin 25 JDK builds with `./gradlew bootJar -x test`, Temurin 25 JRE runs the layered jar). Tests and the `openapi.json` staleness check are not part of the image build; run `./gradlew build` in CI.

The image sets only JVM mechanics in `JAVA_TOOL_OPTIONS`: the heap may use 60 % of the container memory and is given back when the backend is idle, objects have compact headers, and temporary files go to `/tmp/prism`. All application configuration comes from environment variables. Do not set `SPRING_PROFILES_ACTIVE=dev`: the `dev` profile carries local development defaults and must never run in production.

### Memory

The API service needs a memory limit. Coolify's default is `0`, which means none: the JVM then sizes its heap by the memory of the whole machine (on a virtual host, that of the physical machine below it), which caps nothing and lets the kernel stop ClickHouse or Postgres instead.

Set `2g`. The heap then gets 1.2 GB, and the rest is for the JVM itself (450 to 550 MB: code, threads, network buffers). Measured with 8 CPUs under that limit: 1.8 GB at most while a project of 180 million events and 45 million sessions was rebuilt, events arrived at 150,000 a second and dashboards were open. Do not go below `2g`. With more, everything still works the same; it only collects garbage less often.

| Name | Default | Description |
| --- | --- | --- |
| `PRISM_ACTOR_BUILD_REBUILD_MEMORY` | `512MB` | About how much of the heap a rebuild of sessions and profiles takes, whatever the project holds. Less makes rebuilds of large projects slower |
| `JDK_JAVA_OPTIONS` | empty | JVM options that win over those of the image, for example `-XX:MaxRAMPercentage=70` |

A rebuild also writes a temporary file to `/tmp/prism`, 1.6 GB for the project above, and deletes it when it is done. Keep that much disk free, and do not put the directory on a small tmpfs, which counts towards the memory limit.

The limit covers the API only. ClickHouse and Postgres need their own memory on the same host.

### Environment variables

Set these in Coolify's Environment Variables tab for the API service. The app does not start unless every variable without a default is set.

| Name | Required | Description | Format |
| --- | --- | --- | --- |
| `POSTGRES_URL` | yes | JDBC URL of the Postgres database | `jdbc:postgresql://<host>:5432/<database>` |
| `POSTGRES_USER` | yes | Postgres user | |
| `POSTGRES_PASSWORD` | yes | Postgres password | |
| `CLICKHOUSE_URL` | yes | ClickHouse HTTP endpoint | `http://<host>:8123` |
| `CLICKHOUSE_USER` | yes | ClickHouse user | |
| `CLICKHOUSE_PASSWORD` | yes | ClickHouse password | |
| `CLICKHOUSE_DATABASE` | yes | ClickHouse database; created on startup if missing (the user needs `CREATE DATABASE`) | `prism` |
| `CLICKHOUSE_STORAGE_POLICY` | no | Storage policy from the ClickHouse server config for the events table; empty keeps local disk only. See [clickhouse-storage.md](clickhouse-storage.md) | `prism_tiered` |
| `DRAGONFLY_HOST` | yes | Dragonfly (Redis protocol) host | |
| `DRAGONFLY_PORT` | yes | Dragonfly port | `6379` |
| `DRAGONFLY_PASSWORD` | yes | Dragonfly password | |
| `SMTP_HOST` | yes | SMTP server host. STARTTLS is used when the server offers it; implicit TLS (port 465) is not supported | |
| `SMTP_PORT` | yes | SMTP server port | `587` |
| `SMTP_USER` | yes | SMTP user (may be empty; set together with the password to sign in) | |
| `SMTP_PASSWORD` | yes | SMTP password (may be empty) | |
| `SMTP_FROM` | yes | From address for outgoing mail; a name is allowed. Startup fails when it is not a valid address | `prism@<your-domain>` or `Prism <prism@<your-domain>>` |
| `PUBLIC_BASE_URL` | yes | Public URL of the web app. Every link in verification and password reset emails starts with it. Startup fails when it is not an absolute http(s) URL | `https://prism.fascinated.cc` |
| `S3_ENDPOINT` | yes | S3-compatible endpoint | `https://<host>` |
| `S3_REGION` | yes | S3 region | `us-east-1` |
| `S3_BUCKET` | yes | Bucket name; must already exist | |
| `S3_ACCESS_KEY` | yes | S3 access key | |
| `S3_SECRET_KEY` | yes | S3 secret key | |
| `S3_PATH_STYLE` | no (default `false`) | `true` for path-style addressing, needed by most self-hosted S3 (MinIO, RustFS) | `true` / `false` |
| `TOTP_ENCRYPTION_KEY` | yes | Base64 key that encrypts stored 2FA secrets | see below |
| `TOTP_ENCRYPTION_KEY_ID` | yes | Label of the key above, stored with each secret so the key can be rotated | `v1` |
| `MAIL_ENCRYPTION_KEY` | yes | Base64 32-byte key that encrypts queued emails (links and tokens) in the scheduler table | `openssl rand -base64 32` |
| `PRISM_PLUGINS_S3_URL` | no (default `https://s3.fascinated.cc`) | Base https URL of the S3 endpoint hosting plugin builds. Empty turns `GET /api/v1/plugins/minecraft/update` off (404). Startup fails when it is set but is not an absolute https URL | `https://s3.fascinated.cc` |
| `PRISM_PLUGINS_BUCKET` | no (default `prism-plugins`) | Bucket holding the plugin builds. Must not be empty while the S3 URL is set | `prism-plugins` |
| `PRISM_PLUGINS_MINECRAFT_PATH` | no (default `minecraft`) | Folder in the bucket holding the Minecraft builds and `manifest.json`. Must not be empty while the S3 URL is set | `minecraft` |
| `CLIENT_IP_HEADER` | no (default `CF-Connecting-IP`) | Request header holding the real client IP | `CF-Connecting-IP` |
| `CLIENT_IP_TRUSTED_PROXIES` | no (default empty) | Comma-separated addresses or CIDR ranges of the proxies allowed to set that header | `172.18.0.0/16` |

The plugin update endpoint reads `manifest.json` from `<PRISM_PLUGINS_S3_URL>/<PRISM_PLUGINS_BUCKET>/<PRISM_PLUGINS_MINECRAFT_PATH>/` on every request and returns its version and, per platform, the jar's download URL, checksum, size and signature. Nothing is cached, so a published release shows up on the next request. If S3 cannot be read or the manifest is invalid, the endpoint answers `502 plugin_manifest_unavailable`. `scripts/publish-release.sh` writes the manifest next to the jars and checks every signature before upload.

Generate a TOTP key with 32 random bytes:

```sh
openssl rand -base64 32
```

Keep the key stable: changing it without keeping the old one makes existing 2FA secrets unreadable.

`CLIENT_IP_HEADER` is read only when the connection comes from an address in `CLIENT_IP_TRUSTED_PROXIES`. With the default (empty) the header is ignored and the connection's own address is used, so a forged header can never pick a lockout, throttle or audit key. Behind a reverse proxy, set it to the proxy's address or network (for Coolify, the Docker network of the proxy); until then every user appears to come from the proxy's address. Lockouts also count failed logins and second-factor attempts per email from any IP (`PRISM_AUTH_LOCKOUT_ACCOUNT_MAX_ATTEMPTS`, default `20`), so changing IP does not reset the count.

ClickHouse connections are split into two pools so dashboard queries cannot starve ingest. All optional: `PRISM_CLICKHOUSE_INGEST_MAX_CONNECTIONS` (default `256`) and `PRISM_CLICKHOUSE_QUERY_MAX_CONNECTIONS` (`16`, also the most dashboard queries running at once; set it near the cores ClickHouse can give to queries), `PRISM_CLICKHOUSE_CONNECTION_REQUEST_TIMEOUT` (`1s`, how long a call waits for a free connection), `PRISM_CLICKHOUSE_BUFFERED_INSERT_BUSY_TIMEOUT` (`15s`) and `PRISM_CLICKHOUSE_BUFFERED_INSERT_MAX_DATA_SIZE` (`10MB`; how long, or how many bytes, ClickHouse collects the metric points of all senders in a table before it writes them as one part; metric points are acknowledged once ClickHouse has accepted them, so a point is visible to queries only after the timeout, up to this much accepted data is lost if ClickHouse crashes and a failed write is not returned to the sender; a retried batch is still stored once; lower values lose less but create more, smaller parts and more merge work), `PRISM_CLICKHOUSE_CONNECT_TIMEOUT` (`5s`) and `PRISM_CLICKHOUSE_SOCKET_TIMEOUT` (`30s`; keep it above `PRISM_QUERY_MAX_EXECUTION_TIME`, default `10s`). When every connection of a pool is busy for longer than the connection request timeout the call is refused at once with `503 server_busy` and a `Retry-After` header; the ClickHouse clients never retry on their own. The registry scan (event names and property keys for autocomplete) reads a project in pages of `PRISM_REGISTRY_SCAN_PAGE_SIZE` rows (`10000`) with `PRISM_REGISTRY_MAX_EXECUTION_TIME` (`30s`), `PRISM_REGISTRY_MAX_MEMORY_USAGE` (bytes, `2147483648`) and `PRISM_REGISTRY_MAX_ROWS_TO_READ` (`1000000000`) per query.

Ingest events are stored in groups: a request returns once its events are written, after waiting up to `PRISM_INGEST_COMMIT_LINGER` (default `2s`) for others to join. A group is written early at `PRISM_INGEST_COMMIT_MAX_ROWS` (`10000`), `PRISM_INGEST_COMMIT_MAX_BYTES` (`10485760`) or `PRISM_INGEST_COMMIT_MAX_REQUESTS` (`1000`). At most `PRISM_INGEST_COMMIT_QUEUE_BYTES` (`67108864`) wait to be written; a request that finds no room within `PRISM_INGEST_COMMIT_QUEUE_TIMEOUT` (`2s`) gets `503 server_busy`. `PRISM_INGEST_COMMIT_COMMITTERS` (`2`) groups are written at once, and shutdown writes the queued requests for up to `PRISM_INGEST_COMMIT_DRAIN_TIMEOUT` (`20s`). `PRISM_CLICKHOUSE_INSERT_TIMEOUT` (`20s`) is how long one insert may take before it is abandoned.

Other limits, all optional: `PRISM_DASHBOARD_MAX_REVISIONS` (`50`) is how many saved versions of each dashboard are kept, newest first; `PRISM_AUTH_PASSWORD_MAX_CONCURRENT_HASHES` (default `4`) caps password hashes running at once and `PRISM_AUTH_PASSWORD_ACQUIRE_TIMEOUT` (`2s`) is how long a request waits for a slot before getting `503 server_busy`; `PRISM_AUTH_THROTTLE_EMAIL_REQUESTS` (`3`), `PRISM_AUTH_THROTTLE_IP_REQUESTS` (`20`) and `PRISM_AUTH_THROTTLE_WINDOW` (`1h`) limit forgot-password and resend-verification requests (`429 too_many_requests`); `PRISM_AUTH_THROTTLE_FAILED_LOGIN_AUDITS` (`20`) caps failed-login audit rows per email and per IP in the lockout window; `PRISM_AUTH_SESSION_TOUCH_INTERVAL` (`1h`) is how old a session's stored last activity must be before a request refreshes it, so the 30-day idle timeout is accurate to that interval and ordinary requests do not write the session.

Project usage counters (events, bytes, requests, rejected events) are kept in memory and written to Postgres every 30 seconds. Change the pause with `PRISM_METRICS_FLUSH_INTERVAL` (for example `10s`, at least `1s`). They are also written on a graceful shutdown; a crash loses at most one interval of counts. The counters assume a single API instance.

Prism monitors itself: every `PRISM_METRICS_PUBLISH_INTERVAL` (default `15s`, at least `1s`) it stores a snapshot of its own metrics (JVM, HTTP, database pool, scheduled tasks, ClickHouse, ingest, sign-ins, mail) as events in a project named `prism` inside the reserved organisation `prism-internal`. Only instance administrators (the first user created at setup) can see it: `GET /api/v1/admin/metrics` returns the project and the "Prism" dashboard, which ships with the app (it updates with every deploy and is read-only). The events are kept `PRISM_METRICS_INTERNAL_RETENTION_DAYS` days (default `30`, applied when the project is created; change it later in the project settings) and count in the usage stats. Set `PRISM_METRICS_INTERNAL_ENABLED=false` to turn it off: nothing is created or published, and what was stored stays. The actuator stays limited to `/actuator/health`; nothing is exposed for a scraper. Like the usage counters, the metrics assume a single API instance.

Standard Spring variables also work, for example `SERVER_PORT` (the image health check assumes the default `8080`).

### Backing services

- **Postgres**: Flyway creates and migrates the schema on startup. The database must exist.
- **ClickHouse**: on startup the app creates the database named by `CLICKHOUSE_DATABASE` if it is missing (the ClickHouse user needs the `CREATE DATABASE` privilege), then the in-house migrator creates the tables.
- **Dragonfly**: used for auth lockouts.
- **S3 bucket**: must exist and the key must be able to read, write and delete objects. It stores project icons.
- **SMTP**: sends email verification, password reset, password-changed and two-factor notice emails. Mail is queued in Postgres and retried with growing delays when the SMTP server is down, so a short outage loses nothing. Users other than the first admin cannot sign in until they verify their email, so a working SMTP server is required.

### First run

- ClickHouse migrations run at application startup under a lock (the table `schema_migrations_lock`): instances that start together take turns. If a crash leaves the lock behind, the next start breaks it after 5 minutes.
- The first visit to the web app shows the setup screen that creates the initial admin.

### Cloning a Minecraft server

- A server's ID is stored in its plugin config as `server.id`. Delete that line from a copy before the copy starts. Otherwise both servers register as one server, and their history is merged.

### Deleting a Minecraft server's data

- An administrator can delete a server's data from its page. Its events and server metrics are removed; nothing else is.
- Player counts, sessions, profiles, retention and first-entry details stay. Breakdowns show the server as `Deleted server (name)`.
- The server's ID is blocked for good: its plugin stops sending and shows that the server was deleted. To add the server again, remove its `server.id` line and reload, and it registers as a new server.
- The deletion runs in the background while other servers keep sending. It resumes after a restart and can be retried if it stops.

### Resetting a user's 2FA

A user who lost both their authenticator and their recovery codes can only be rescued from the host. Run the API image once with the email as a startup property; the process resets the account and exits (0 on success, 1 when no account has that email):

```sh
docker run --rm --env-file prism.env <api image> --prism.admin.reset-2fa=user@example.com --server.port=0
```

On Coolify, run the same command in the API container's terminal (`java -jar prism.jar --prism.admin.reset-2fa=user@example.com --server.port=0`). The reset removes the secret and recovery codes, signs the user out everywhere, lifts their login lockouts and emails them a notice. They sign in with their password and can set 2FA up again. There is no reset in the web app.

### Temp directory and WebP

Project icons are encoded to WebP with a `cwebp` binary that the library extracts into `java.io.tmpdir` and executes. The image already points `java.io.tmpdir` at `/tmp/prism`, owned by the non-root `prism` user. If you mount a volume or change the tmpfs settings, keep that directory writable and not mounted `noexec`, otherwise icon uploads fail.

### Geography

Prism resolves a country from an event's IP address with MaxMind's GeoLite2 Country database. Set the account id and licence key as secrets on the API service:

- `GEO_ACCOUNT_ID`: the MaxMind account id.
- `GEO_LICENSE_KEY`: the MaxMind licence key.

The API downloads the database on start when it is missing or expired, and checks for a newer version daily; it downloads only when the published checksum has changed. The database is not bundled with the image. Without a licence key nothing is downloaded and no country is resolved; the admin metrics page shows the reason.

The database lives in `PRISM_GEO_DIRECTORY` (default `/var/lib/prism/geo`). Mount a persistent volume there, owned by the `prism` user, so a restart does not wait for a new download. When several API instances share the volume, the first one to refresh writes the file and the others pick it up within 5 minutes. Set `PRISM_GEO_ENABLED=false` to turn geography off entirely.

For a local run outside the image, point `PRISM_GEO_DIRECTORY` at a writable host folder, for example `./data/geo`, because `/var/lib/prism/geo` exists only in the image.

This product includes GeoLite2 data created by MaxMind.

### Routing `/api`

The web hostname serves both services. In Coolify, give the API service the domain with a path prefix, for example `https://prism.fascinated.cc/api`, and keep the web service on `https://prism.fascinated.cc`. Traefik picks the longest matching rule, so `/api/...` reaches the API and everything else reaches the web app. Do not strip the prefix: the API's routes already start with `/api` (`/api/v1/...`).

Only `/api` should be routed publicly. `/actuator` (health only) lives outside that prefix and stays internal. The OpenAPI schema and Swagger UI are disabled in production; they are only served when the `dev` profile is active.

## Web service

### Build settings

| Setting | Value |
| --- | --- |
| Build pack | Dockerfile |
| Base directory | `frontend` |
| Dockerfile location | `/Dockerfile` |
| Port exposed | `3000` |
| Health check | built into the image: `GET /healthz` on the container port |

The image builds with `bun install --frozen-lockfile` and `bun run build`, then runs `bun server.ts` as the non-root `bun` user. No build arguments are needed; the Docker context is `frontend/` only.

### Environment variables

| Name | Required | Description | Format |
| --- | --- | --- | --- |
| `PRISM_API_URL` | yes | Base URL the web server uses to call the API while rendering pages. The server refuses to start without it. | `http://prism.fascinated.cc` |
| `PORT` | no (default `3000`) | Port the web server listens on (the image health check follows it) | `3000` |

`PRISM_API_URL` is the public hostname, with no `/api` suffix: the web server calls the API through the same Traefik route the browser uses (`/api` on the public hostname). It is not an internal container address, so it stays valid across redeploys.

### Routing

One domain, two services:

| Service | Domains field in Coolify | Port |
| --- | --- | --- |
| Web | `https://prism.fascinated.cc` | `3000` |
| API | `https://prism.fascinated.cc/api` | `8080` |

- Traefik matches the longest path, so `/api/...` goes to the API and everything else to the web service.
- Do not strip the `/api` prefix: the API serves its routes under `/api` itself.
- Put the domain in Cloudflare behind the proxy (orange cloud). Cloudflare sets `CF-Connecting-IP`, which the API reads for the client IP (`CLIENT_IP_HEADER`). Set `CLIENT_IP_TRUSTED_PROXIES` to the proxy's network so the header is trusted, and do not expose the API origin directly.
- Set the API's `PUBLIC_BASE_URL` to `https://prism.fascinated.cc`.
