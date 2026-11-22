#!/usr/bin/env bash
# ShipOrbit backend deploy to AWS EC2 (shiporbit-prod). Run from the backend folder on your Mac.
#
#   ./deploy.sh               test, build, upload, restart, health check (rolls back if unhealthy)
#   ./deploy.sh --skip-tests  same, without ./gradlew test
#   ./deploy.sh rollback      restore the previous war and restart
#   ./deploy.sh logs          last 100 log lines
#   ./deploy.sh status        service status + health
#
# Override defaults with env vars, e.g. SERVER=ubuntu@1.2.3.4 ./deploy.sh
set -euo pipefail

SERVER="${SERVER:-ubuntu@13.204.186.240}"
KEY="${KEY:-$HOME/.ssh/shiporbit-key.pem}"
HEALTH_URL="${HEALTH_URL:-https://api.shiporbit.in/actuator/health}"
HEALTH_WAIT_SECONDS="${HEALTH_WAIT_SECONDS:-120}"

cd "$(dirname "$0")"
remote() { ssh -i "$KEY" -o ConnectTimeout=10 "$SERVER" "$@"; }

health_ok() { curl -fsS --max-time 5 "$HEALTH_URL" 2>/dev/null | grep -q '"status":"UP"'; }

wait_healthy() {
  echo "==> Waiting up to ${HEALTH_WAIT_SECONDS}s for $HEALTH_URL"
  local waited=0
  sleep 10
  while (( waited < HEALTH_WAIT_SECONDS )); do
    if health_ok; then echo "==> Healthy"; return 0; fi
    sleep 5; waited=$((waited + 5))
  done
  return 1
}

rollback() {
  echo "==> Rolling back to app.war.prev"
  remote 'test -f /opt/shiporbit/app.war.prev || { echo "No previous war on server"; exit 1; }
          sudo cp /opt/shiporbit/app.war.prev /opt/shiporbit/app.war
          sudo chown shiporbit:shiporbit /opt/shiporbit/app.war
          sudo systemctl restart shiporbit'
  wait_healthy && echo "==> Rollback done" || { echo "!! Still unhealthy after rollback: ./deploy.sh logs"; exit 1; }
}

case "${1:-deploy}" in
  rollback) rollback; exit 0 ;;
  logs)     remote 'sudo journalctl -u shiporbit -n 100 --no-pager'; exit 0 ;;
  status)   remote 'systemctl status shiporbit --no-pager | head -5'; health_ok && echo "Health: UP" || echo "Health: DOWN"; exit 0 ;;
  deploy|--skip-tests) ;;
  *) echo "Usage: ./deploy.sh [--skip-tests|rollback|logs|status]"; exit 1 ;;
esac

if [[ "${1:-}" == "--skip-tests" ]]; then
  echo "==> Building war (tests skipped)"
  ./gradlew clean bootWar -x test
else
  echo "==> Running tests and building war"
  ./gradlew clean test bootWar
fi

WAR=$(ls build/libs/*.war | grep -v -- '-plain.war' | head -1)
[[ -f "$WAR" ]] || { echo "!! No war found in build/libs"; exit 1; }
echo "==> Uploading $WAR"
scp -i "$KEY" "$WAR" "$SERVER:/tmp/app.war"

echo "==> Installing and restarting (previous war kept as app.war.prev)"
remote 'sudo cp /opt/shiporbit/app.war /opt/shiporbit/app.war.prev 2>/dev/null || true
        sudo mv /tmp/app.war /opt/shiporbit/app.war
        sudo chown shiporbit:shiporbit /opt/shiporbit/app.war
        sudo systemctl restart shiporbit'

if wait_healthy; then
  echo "==> Deployed. Note: Flyway migrations are not undone by a rollback."
else
  echo "!! New version unhealthy. Last log lines:"
  remote 'sudo journalctl -u shiporbit -n 40 --no-pager' || true
  rollback
  exit 1
fi
