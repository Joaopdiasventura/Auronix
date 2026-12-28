from __future__ import annotations

import json
import math
import uuid
from datetime import datetime
from pathlib import Path
from typing import Any

from .contracts import ENVELOPE_FIELDS, EVENT_FIELDS, FEATURE_SCHEMA_VERSION, FEATURES


def _aware_timestamp(value: Any) -> datetime:
    if not isinstance(value, str):
        raise ValueError("occurredAt must be a timezone-aware ISO-8601 string")
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError as error:
        raise ValueError("occurredAt must be a valid ISO-8601 timestamp") from error
    if parsed.tzinfo is None or parsed.utcoffset() is None:
        raise ValueError("occurredAt must include a timezone")
    return parsed


def _uuid(value: Any, name: str) -> str:
    if not isinstance(value, str):
        raise ValueError(f"{name} must be a UUID string")
    try:
        return str(uuid.UUID(value))
    except ValueError as error:
        raise ValueError(f"{name} must be a UUID string") from error


def validate_jsonl(path: Path) -> dict[str, Any]:
    accounts_path = path.with_suffix(".accounts.json")
    account_ids: set[str] = set()
    user_to_account: dict[str, str] = {}
    if accounts_path.exists():
        inventory = json.loads(accounts_path.read_text(encoding="utf-8"))
        for account in inventory.get("accounts", []):
            account_id = _uuid(account.get("accountId"), "accounts.accountId")
            user_id = _uuid(account.get("userId"), "accounts.userId")
            if account_id in account_ids or user_id in user_to_account:
                raise ValueError("account inventory contains duplicate IDs")
            account_ids.add(account_id)
            user_to_account[user_id] = account_id
            balance = account.get("initialBalance")
            if type(balance) is not int or balance < 0:
                raise ValueError("accounts.initialBalance must be a non-negative integer")

    seen_ids: set[str] = set()
    accepted = 0
    rejected = 0
    reasons: dict[str, int] = {}
    rejected_rows: list[dict[str, Any]] = []
    previous_timestamp: datetime | None = None
    with path.open(encoding="utf-8") as stream:
        for line_number, line in enumerate(stream, start=1):
            try:
                row = json.loads(line)
                if not isinstance(row, dict) or set(row) != ENVELOPE_FIELDS:
                    raise ValueError("envelope must contain exactly event, payerAccountId, occurredAt, featureSchemaVersion, features, isFraud, scenario")
                if type(row["featureSchemaVersion"]) is not int or row["featureSchemaVersion"] != FEATURE_SCHEMA_VERSION:
                    raise ValueError("unsupported featureSchemaVersion")
                event = row["event"]
                if not isinstance(event, dict) or set(event) != EVENT_FIELDS:
                    raise ValueError("event must match CreateTransferEvent fields exactly")
                event_id = _uuid(event.get("eventId"), "event.eventId")
                payer = _uuid(event.get("payerUserId"), "event.payerUserId")
                payee = _uuid(event.get("payeeAccountId"), "event.payeeAccountId")
                source_account = _uuid(row.get("payerAccountId"), "payerAccountId")
                if event_id in seen_ids:
                    raise ValueError("duplicate eventId")
                if payer not in user_to_account and account_ids:
                    raise ValueError("payerUserId is not present in account inventory")
                if payee not in account_ids and account_ids:
                    raise ValueError("payeeAccountId is not present in account inventory")
                if user_to_account and user_to_account[payer] != source_account:
                    raise ValueError("payerAccountId does not match payerUserId")
                if source_account == payee:
                    raise ValueError("payer and payee accounts must differ")
                if type(event.get("amount")) is not int or event["amount"] <= 0:
                    raise ValueError("event.amount must be a positive integer in minor units")
                timestamp = _aware_timestamp(row.get("occurredAt"))
                if previous_timestamp is not None and timestamp <= previous_timestamp:
                    raise ValueError("occurredAt timestamps must be strictly increasing")
                features = row["features"]
                if not isinstance(features, dict) or tuple(features.keys()) != FEATURES:
                    raise ValueError("feature names or order do not match feature schema version 1")
                for name, value in features.items():
                    expected_type = (bool,) if name == "is_new_beneficiary" else (int, float)
                    if type(value) not in expected_type or not math.isfinite(float(value)):
                        raise ValueError(f"feature {name} has an invalid type or non-finite value")
                if features["amount_minor"] != event["amount"] or features["amount_minor"] <= 0:
                    raise ValueError("features.amount_minor must equal positive event.amount")
                if features["account_age_days"] < 0 or features["outgoing_count_last_hour"] < 0 or features["outgoing_count_last_24h"] < 0:
                    raise ValueError("account age and historical counts must be non-negative")
                if not 0 <= features["minutes_since_last_outgoing"] <= 43_200:
                    raise ValueError("minutes_since_last_outgoing must be in [0, 43200]")
                if type(features["is_new_beneficiary"]) is not bool:
                    raise ValueError("is_new_beneficiary must be boolean")
                if features["beneficiary_count_last_30d"] < 0 or features["amount_vs_median_30d"] <= 0:
                    raise ValueError("beneficiary count and amount ratio are outside their valid ranges")
                if type(row["isFraud"]) is not bool:
                    raise ValueError("isFraud must be boolean")
                if not isinstance(row["scenario"], str) or not row["scenario"]:
                    raise ValueError("scenario must be a non-empty report label")
                seen_ids.add(event_id)
                previous_timestamp = timestamp
                accepted += 1
            except (json.JSONDecodeError, ValueError, TypeError, KeyError) as error:
                rejected += 1
                reason = str(error) or "malformed record"
                reasons[reason] = reasons.get(reason, 0) + 1
                rejected_rows.append({"line": line_number, "reason": reason})
    report = {
        "path": str(path),
        "accepted": accepted,
        "rejected": rejected,
        "rejectionReasons": reasons,
        "rejectedRows": rejected_rows,
        "featureSchemaVersion": 1,
    }
    return report
