#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

docker compose --env-file .env.example config --quiet
bash -n scripts/bootstrap-fraud-model.sh scripts/check-local-dev.sh
sh -n scripts/postgres-init.sh
scripts/bootstrap-fraud-model.sh --offline-check --env-file .env.example

if command -v uv >/dev/null 2>&1; then
  (cd models && uv sync --locked --extra test && uv run pytest)
elif [[ -x models/.venv/bin/uv ]]; then
  (cd models && .venv/bin/uv sync --locked --extra test && .venv/bin/uv run pytest)
else
  echo "Install uv to run the Python test suite (https://docs.astral.sh/uv/getting-started/installation/)." >&2
  exit 1
fi
