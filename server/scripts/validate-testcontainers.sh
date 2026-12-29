#!/usr/bin/env bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SERVER_ROOT="$(cd -- "$SCRIPT_DIR/.." && pwd)"
cd "$SERVER_ROOT"

for command_name in docker python3 java; do
  command -v "$command_name" >/dev/null 2>&1 || {
    printf 'error: %s is required for Testcontainers validation\n' "$command_name" >&2
    exit 127
  }
done
./mvnw -q -Dtest=FinancePostgresIntegrationTest test
report="target/surefire-reports/TEST-dev.joaopdias.auronix.integration.FinancePostgresIntegrationTest.xml"
python3 - "$report" <<'PY'
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

report = Path(sys.argv[1])
if not report.is_file():
    raise SystemExit(f"Testcontainers report was not generated: {report}")
suite = ET.parse(report).getroot()
tests = int(suite.attrib.get("tests", "0"))
failures = int(suite.attrib.get("failures", "0"))
errors = int(suite.attrib.get("errors", "0"))
skipped = int(suite.attrib.get("skipped", "0"))
if tests < 1 or failures or errors or skipped:
    raise SystemExit(f"Testcontainers validation failed: tests={tests} failures={failures} errors={errors} skipped={skipped}")
print(f"Testcontainers validation passed: tests={tests} failures={failures} errors={errors} skipped={skipped}")
PY
