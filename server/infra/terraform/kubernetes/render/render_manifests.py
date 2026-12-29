#!/usr/bin/env python3
"""Render the repository's Kustomize overlay and expose documents to Terraform."""

from __future__ import annotations

import json
import os
import subprocess
import sys
from pathlib import Path


def main() -> int:
    query = json.load(sys.stdin)
    server_root = Path(__file__).resolve().parents[4]
    overlay = query["environment"]
    if overlay not in {"staging", "production"}:
        raise ValueError("environment must be staging or production")
    rendered = subprocess.run(
        ["kubectl", "kustomize", str(server_root / "k8s" / "overlays" / overlay)],
        check=True,
        capture_output=True,
        text=True,
        env=os.environ.copy(),
    ).stdout
    replacements = {
        "auronix-server:local": query["server_image"],
        "auronix-client:local": query["client_image"],
        "__AURONIX_INGRESS_HOST__": query["ingress_host"],
        "__AURONIX_CERTIFICATE_ARN__": query["certificate_arn"],
        "__AURONIX_EXTERNAL_SECRETS_ROLE_ARN__": query["external_secrets_role_arn"],
        "__AURONIX_AWS_REGION__": query["aws_region"],
        "__AURONIX_SECRET_NAME__": query["secrets_manager_secret_name"],
    }
    for before, after in replacements.items():
        rendered = rendered.replace(before, after)
    documents = [part.strip() for part in rendered.split("\n---\n") if part.strip()]
    if not documents:
        raise ValueError("Kustomize returned no resources")
    if "__AURONIX_" in rendered:
        raise ValueError("Kustomize output still contains unresolved infrastructure values")
    json.dump({f"manifest_{index:04d}": body for index, body in enumerate(documents)}, sys.stdout)
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except Exception as error:  # external data source expects errors on stderr and non-zero exit.
        print(f"Kustomize manifest render failed: {error}", file=sys.stderr)
        raise SystemExit(1)
