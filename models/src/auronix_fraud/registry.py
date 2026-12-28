from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
from typing import Any

import psycopg
from psycopg.conninfo import make_conninfo

from .contracts import validate_model_contract


def database_url() -> str:
    url = os.environ.get("AURONIX_MODEL_DATABASE_URL")
    if url:
        return url
    host = os.environ.get("AURONIX_MODEL_DB_HOST", "localhost")
    port = os.environ.get("AURONIX_MODEL_DB_PORT", "5432")
    name = os.environ.get("AURONIX_MODEL_DB_NAME", "auronix")
    user = os.environ.get("AURONIX_MODEL_DB_USER")
    password = os.environ.get("AURONIX_MODEL_DB_PASSWORD")
    if not user or not password:
        raise ValueError("set AURONIX_MODEL_DATABASE_URL or AURONIX_MODEL_DB_USER and AURONIX_MODEL_DB_PASSWORD")
    return make_conninfo(host=host, port=port, dbname=name, user=user, password=password)


def publish_candidate(artifact_path: Path) -> dict[str, Any]:
    artifact = json.loads(artifact_path.read_text(encoding="utf-8"))
    validate_model_contract(artifact)
    canonical = json.dumps(artifact, sort_keys=True, separators=(",", ":"), allow_nan=False).encode()
    checksum = hashlib.sha256(canonical).hexdigest()
    with psycopg.connect(database_url()) as connection:
        connection.execute(
            """INSERT INTO fraud_model_versions
               (model_version, algorithm, feature_schema_version, feature_names, artifact, artifact_payload, checksum, provenance, active)
               VALUES (%s, %s, %s, %s::jsonb, %s::jsonb, %s, %s, %s::jsonb, false)
               ON CONFLICT (model_version) DO NOTHING""",
            (artifact["modelVersion"], artifact["algorithm"], artifact["featureSchemaVersion"],
             json.dumps(artifact["features"]), canonical.decode(), canonical.decode(), checksum, json.dumps(artifact["provenance"])),
        )
        stored = connection.execute("SELECT checksum FROM fraud_model_versions WHERE model_version = %s", (artifact["modelVersion"],)).fetchone()
        if not stored or stored[0] != checksum:
            raise ValueError("model version already exists with different content")
    return {"modelVersion": artifact["modelVersion"], "checksum": checksum, "active": False}


def promote_candidate(version: str, actor: str, reason: str) -> None:
    with psycopg.connect(database_url()) as connection:
        connection.execute("SELECT promote_fraud_model(%s, %s, %s)", (version, actor, reason))
