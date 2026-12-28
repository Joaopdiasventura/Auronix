#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

OFFLINE_CHECK=0
ENV_FILE=""
while (($#)); do
  case "$1" in
    --offline-check)
      OFFLINE_CHECK=1
      shift
      ;;
    --env-file)
      if (($# < 2)); then
        echo "--env-file requires a path" >&2
        exit 2
      fi
      ENV_FILE="$2"
      shift 2
      ;;
    -h|--help)
      cat <<'HELP'
Usage: scripts/bootstrap-fraud-model.sh [--offline-check] [--env-file PATH]

Normal mode starts PostgreSQL and the server migration, validates the generated
dataset, trains/evaluates a candidate, publishes it, promotes it, and verifies
the active model. --offline-check runs the deterministic data/model stages
without starting infrastructure or connecting to PostgreSQL.
HELP
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 2
      ;;
  esac
done

if [[ -z "$ENV_FILE" ]]; then
  if [[ -f .env ]]; then
    ENV_FILE=.env
  elif ((OFFLINE_CHECK)) && [[ -f .env.example ]]; then
    ENV_FILE=.env.example
  else
    echo "Missing .env. Create it with: cp .env.example .env" >&2
    exit 1
  fi
fi
if [[ ! -f "$ENV_FILE" ]]; then
  echo "Environment file not found: $ENV_FILE" >&2
  exit 1
fi

compose() {
  docker compose --env-file "$ENV_FILE" "$@"
}

if ! compose config --quiet; then
  echo "Compose configuration is invalid; check $ENV_FILE and the required variables." >&2
  exit 1
fi

if ((OFFLINE_CHECK)); then
  echo "Building fraud-model tooling for offline pipeline validation..."
  compose build fraud-model
else
  echo "Starting database, broker/cache, and the server migration..."
  if ! compose up -d --wait --wait-timeout 180 server; then
    echo "The local stack did not become healthy. Inspect it with: make logs" >&2
    exit 1
  fi

  echo "Checking the migrated registry and granting local registry roles..."
  if ! compose exec -T db sh -ec 'psql --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" --set ON_ERROR_STOP=1 --set app_user="$AURONIX_APP_DB_USER" --set publisher_user="$AURONIX_MODEL_DB_USER"' < models/registry_permissions.sql; then
    echo "Fraud registry migration or local database roles are not ready; inspect server and database logs." >&2
    exit 1
  fi
fi

echo "Running deterministic generate, validate, train, and evaluate stages..."
mkdir -p .local/fraud
if ((OFFLINE_CHECK)); then
  OFFLINE_FLAG=1
else
  OFFLINE_FLAG=0
fi
SOURCE_COMMIT="${AURONIX_SOURCE_COMMIT:-$(git -C "$ROOT_DIR" rev-parse HEAD)}"
compose run --rm -T --no-deps \
  --user "$(id -u):$(id -g)" \
  --env BOOTSTRAP_OFFLINE_CHECK="$OFFLINE_FLAG" \
  --env AURONIX_SOURCE_COMMIT="$SOURCE_COMMIT" \
  --entrypoint sh fraud-model -s <<'MODEL_SCRIPT'
set -eu
DATASET=/work/data/auronix_synthetic.jsonl
REPORT=/work/data/auronix_synthetic.validation.json
ARTIFACT=/work/data/fraud_model_candidate.json

auronix-fraud generate \
  --seed "$AURONIX_FRAUD_SEED" \
  --accounts "$AURONIX_FRAUD_ACCOUNT_COUNT" \
  --events "$AURONIX_FRAUD_EVENT_COUNT" \
  --duration-days "$AURONIX_FRAUD_DURATION_DAYS" \
  --fraud-rate "$AURONIX_FRAUD_RATE" \
  --output "$DATASET"
auronix-fraud validate "$DATASET" --report "$REPORT"
auronix-fraud train "$DATASET" \
  --seed "$AURONIX_FRAUD_TRAIN_SEED" \
  --target-recall "$AURONIX_FRAUD_TARGET_RECALL" \
  --max-review-rate "$AURONIX_FRAUD_MAX_REVIEW_RATE" \
  --output "$ARTIFACT"
auronix-fraud evaluate "$DATASET" "$ARTIFACT"

if [ "$BOOTSTRAP_OFFLINE_CHECK" = 1 ]; then
  echo "Offline check passed; no database publication was attempted."
  exit 0
fi

model_version=$(python - "$ARTIFACT" <<'PY'
import json
import sys
from pathlib import Path
print(json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))["modelVersion"])
PY
)
echo "Publishing inactive candidate $model_version..."
auronix-fraud publish "$ARTIFACT"

active_model_version() {
  python -c 'import os, psycopg; connection = psycopg.connect(host=os.environ["AURONIX_MODEL_DB_HOST"], port=int(os.environ["AURONIX_MODEL_DB_PORT"]), dbname=os.environ["AURONIX_MODEL_DB_NAME"], user=os.environ["AURONIX_MODEL_DB_USER"], password=os.environ["AURONIX_MODEL_DB_PASSWORD"]); row = connection.execute("SELECT model_version FROM fraud_model_versions WHERE active").fetchone(); print(row[0] if row else ""); connection.close()'
}

active_version=$(active_model_version)
if [ "$active_version" != "$model_version" ]; then
  echo "Promoting $model_version..."
  auronix-fraud promote "$model_version" \
    --actor "$AURONIX_MODEL_PROMOTION_ACTOR" \
    --reason "$AURONIX_MODEL_PROMOTION_REASON"
fi

active_version=$(active_model_version)
if [ "$active_version" != "$model_version" ]; then
  echo "Registry verification failed: expected $model_version, found ${active_version:-no active model}." >&2
  exit 1
fi
echo "Active fraud model: $active_version"
MODEL_SCRIPT
