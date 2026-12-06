#!/usr/bin/env bash
# Starts a khayalia-server image and checks authenticated readiness and that anonymous access is rejected.
# Usage: smoke-test-server-image.sh <image>
set -euo pipefail
image=${1:?image required}
token=$(openssl rand -hex 32)
name=khayalia-smoke-$$
docker run -d --name "$name" -p 8780:8780 -e KHAYALIA_API_TOKEN="$token" "$image" >/dev/null
trap 'docker rm -f "$name" >/dev/null' EXIT
for _ in $(seq 1 60); do
  if curl -fsS -m 5 -H "Authorization: Bearer $token" http://127.0.0.1:8780/api/v1/capabilities >/dev/null; then
    status=$(curl -s -m 5 -o /dev/null -w '%{http_code}' http://127.0.0.1:8780/api/v1/projects)
    echo "authenticated: ready, anonymous: $status"
    test "$status" = 401
    health=$(curl -fsS -m 5 http://127.0.0.1:8780/actuator/health/readiness)
    echo "anonymous readiness: $health"
    echo "$health" | grep -q '"status":"UP"'
    docker exec "$name" sh -c 'test -f /data/studio.mv.db && test "$(id -u)" != 0'
    echo "smoke test passed"
    exit 0
  fi
  sleep 2
done
docker logs "$name"
echo "server did not become ready" >&2
exit 1
