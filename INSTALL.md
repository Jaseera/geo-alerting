# INSTALL

Target: Linux x86_64, Docker Engine with the Compose plugin. Every command below uses only
`docker`, `docker compose`, `tar`, `gzip`, `cat` and `sha256sum`. Nothing is built or pulled.

* Users file: `geofence-1.0.0/secrets/users.json` (same format as seed-users.sample.json). Secret: never in an image.
* DB password: generated on the target at first start into a Docker volume; there is nothing to set.
* Console and API: **http://<host>:8080/** (API under /api/v1, readiness at /health).

Verify the download first: `sha256sum -c SHA256SUMS` (release) and, inside the bundle, `cd geofence-1.0.0 && sha256sum -c SHA256SUMS`.

## Start v1.0.0 on an empty database (5 commands)
```
tar -xf geofence-1.0.0.tar
docker load -i geofence-1.0.0/images/geofence-images.tar.gz
cat /path/to/users.json > geofence-1.0.0/secrets/users.json
docker compose --project-directory geofence-1.0.0 --profile tools run --rm migrate
docker compose --project-directory geofence-1.0.0 up -d --wait
```

## Stop / reset
`docker compose --project-directory geofence-1.0.0 down` (keeps data) · add `-v` to delete the database.
