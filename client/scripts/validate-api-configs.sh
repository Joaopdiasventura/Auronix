#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
CLIENT_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"

for tool in node yarn python3; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    printf 'error: required command not found: %s\n' "$tool" >&2
    exit 127
  fi
done

python3 - "$CLIENT_ROOT/package.json" <<'PY'
import json
import sys
from pathlib import Path

package = json.loads(Path(sys.argv[1]).read_text())
if package.get("scripts", {}).get("start") != "ng serve --configuration development":
    raise SystemExit("npm start must explicitly use the Angular development configuration")
PY

temporary_dir="$(mktemp -d)"
trap 'rm -rf "$temporary_dir"' EXIT

check_build() {
  local configuration="$1" expected="$2" output_dir="$temporary_dir/$1"
  printf '\n==> Angular API configuration: %s\n' "$configuration"
  yarn build --configuration="$configuration" --output-path="$output_dir"
  python3 - "$output_dir/browser" "$configuration" "$expected" \
    'http://localhost:8080' 'https://api-auronix.joaopdias.dev.br' '/api' <<'PY'
import sys
from pathlib import Path

bundle_dir = Path(sys.argv[1])
configuration = sys.argv[2]
expected = sys.argv[3]
targets = sys.argv[4:]
bundles = list(bundle_dir.rglob("*.js"))
if not bundles:
    raise SystemExit(f"{configuration}: Angular emitted no JavaScript bundles in {bundle_dir}")
content = "\n".join(bundle.read_text(errors="replace") for bundle in bundles)
if expected not in content:
    raise SystemExit(f"{configuration}: expected API base URL {expected!r} is missing")
for target in targets:
    if target != expected and target != "/api" and target in content:
        raise SystemExit(f"{configuration}: unexpected API base URL {target!r} is present")
print(f"{configuration}: API base URL is exactly {expected}")
PY
}

cd "$CLIENT_ROOT"
check_build development 'http://localhost:8080'
check_build production 'https://api-auronix.joaopdias.dev.br'
check_build kubernetes '/api'
printf '\nAngular API configuration validation passed.\n'
