#!/usr/bin/env bash
# Produces the offline bundle for a release. Run on an ONLINE laptop with Docker + buildx.
#   scripts/build-bundle.sh 1.1.0          -> dist/geofence-1.1.0.tar + dist/SHA256SUMS
# The bundle holds the images of v1.0.0 AND v1.1.0 (built from the git tags), so the target can
# run either and do the rolling upgrade without pulling anything.
set -euo pipefail
VERSION="${1:?usage: build-bundle.sh <version>}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/dist"; STAGE="$OUT/geofence-$VERSION"
PG_IMAGE="postgres:16.10-alpine"
rm -rf "$STAGE"; mkdir -p "$STAGE/images" "$STAGE/secrets" "$STAGE/rollback"

build_tag() {   # $1 = version; builds from the matching git tag in a throw-away worktree
  local v="$1" wt; wt="$(mktemp -d)"
  git -C "$ROOT" worktree add --detach "$wt" "v$v" >/dev/null
  # Remove the worktree even when a build fails.
  trap "git -C '$ROOT' worktree remove --force '$wt' >/dev/null 2>&1 || true" EXIT
  # Source code from the tag, build recipe (Dockerfile) from this checkout, so a fix to the
  # recipe applies to every version in the bundle without changing the tagged code.
  docker buildx build --platform linux/amd64 --load -f "$ROOT/backend/Dockerfile" -t "geofence-api:$v" "$wt/backend"
  docker buildx build --platform linux/amd64 --load -t "geofence-console:$v" "$wt/console"
  git -C "$ROOT" worktree remove --force "$wt"
}
for v in 1.0.0 "$VERSION"; do build_tag "$v"; done
docker pull --platform linux/amd64 "$PG_IMAGE"

IMAGES=("$PG_IMAGE" geofence-api:1.0.0 geofence-console:1.0.0 "geofence-api:$VERSION" "geofence-console:$VERSION")
for i in "${IMAGES[@]}"; do
  arch="$(docker image inspect "$i" --format '{{.Os}}/{{.Architecture}}')"
  [ "$arch" = "linux/amd64" ] || { echo "ERROR: $i is $arch, not linux/amd64" >&2; exit 1; }
done
docker save "${IMAGES[@]}" | gzip -1 > "$STAGE/images/geofence-images.tar.gz"

cp "$ROOT/deploy/compose.yaml" "$STAGE/"
sed "s/=1.0.0/=$VERSION/" "$ROOT/deploy/.env" > "$STAGE/.env"
cp "$ROOT/deploy/secrets/README.txt" "$STAGE/secrets/"
cp "$ROOT"/deploy/rollback/*.sql "$STAGE/rollback/" 2>/dev/null || true
cp "$ROOT/INSTALL.md" "$ROOT"/docs/*.md "$STAGE/"
(cd "$STAGE" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)

tar -C "$OUT" -cf "$OUT/geofence-$VERSION.tar" "geofence-$VERSION"
(cd "$OUT" && sha256sum "geofence-$VERSION.tar" > SHA256SUMS)
ls -lh "$OUT"
echo "Release files: dist/geofence-$VERSION.tar and dist/SHA256SUMS (attach both to the GitHub release v$VERSION)"
