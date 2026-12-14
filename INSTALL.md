# INSTALL

Target: Linux x86_64, Docker Engine with the Compose plugin. Every command below uses only
`docker`, `docker compose`, `tar`, `gzip`, `cat` and `sha256sum`. Nothing is built or pulled.

* Users file: `geofence-1.1.0/secrets/users.json` (same format as seed-users.sample.json). Secret: never in an image.
* DB password: generated on the target at first start into a Docker volume; there is nothing to set.
* Console and API: **http://<host>:8080/** (API under /api/v1, readiness at /health).

Verify the download first: `sha256sum -c SHA256SUMS` (release) and, inside the bundle, `cd geofence-1.1.0 && sha256sum -c SHA256SUMS`.

## (a) Start v1.1.0 on an empty database (5 commands)
```
tar -xf geofence-1.1.0.tar
docker load -i geofence-1.1.0/images/geofence-images.tar.gz
cat /path/to/users.json > geofence-1.1.0/secrets/users.json
docker compose --project-directory geofence-1.1.0 --profile tools run --rm migrate
docker compose --project-directory geofence-1.1.0 up -d --wait
```

## (b) Start v1.0.0 on an empty database
Same bundle (it carries both versions); the variables select the 1.0.0 images:
```
tar -xf geofence-1.1.0.tar
docker load -i geofence-1.1.0/images/geofence-images.tar.gz
cat /path/to/users.json > geofence-1.1.0/secrets/users.json
TOOLS_VERSION=1.0.0 docker compose --project-directory geofence-1.1.0 --profile tools run --rm migrate
API1_VERSION=1.0.0 API2_VERSION=1.0.0 CONSOLE_VERSION=1.0.0 docker compose --project-directory geofence-1.1.0 up -d --wait
```

## (c) Upgrade a running v1.0.0 to v1.1.0, one instance at a time (docs/CR-1.md)
Traffic keeps flowing. After each step: check `docker compose ... ps` (all healthy) and the verification in CR-1.md.
Set `D=geofence-1.1.0` is not needed; commands are written out in full.
```
# 1 expand schema (old instances keep working; trigger fills source_type for their writes)
docker compose --project-directory geofence-1.1.0 --profile tools run --rm -e APP_MIGRATE_TARGET=3 migrate
# 2 upgrade api1, wait healthy; then api2  (nginx sends traffic to the other instance meanwhile)
API2_VERSION=1.0.0 docker compose --project-directory geofence-1.1.0 up -d --no-deps --wait api1
docker compose --project-directory geofence-1.1.0 up -d --no-deps --wait api2
docker compose --project-directory geofence-1.1.0 up -d --no-deps --wait console
# 3 backfill old rows (throttled, resumable: re-run after any stop)
docker compose --project-directory geofence-1.1.0 --profile tools run --rm backfill
# 4 contract: NOT NULL (fails safely and changes nothing if any row is still NULL)
docker compose --project-directory geofence-1.1.0 --profile tools run --rm migrate
```
Rollback per step: see the table in CR-1.md (`API1_VERSION=1.0.0 ... up -d --no-deps --wait api1`, SQL in `rollback/`).

## Stop / reset
`docker compose --project-directory geofence-1.1.0 down` (keeps data) · add `-v` to delete the database.
