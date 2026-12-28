from __future__ import annotations

import json
import random
import statistics
import uuid
from collections import defaultdict
from datetime import datetime, timedelta, timezone
from pathlib import Path

from .contracts import FEATURE_SCHEMA_VERSION, FEATURES, GENERATOR_VERSION

NAMESPACE = uuid.NAMESPACE_URL
START = datetime(2026, 1, 1, tzinfo=timezone.utc)


def stable_id(seed: int, kind: str, value: str) -> str:
    return str(uuid.uuid5(NAMESPACE, f"auronix-synthetic:{seed}:{kind}:{value}"))


def generate_dataset(
    output: Path,
    *,
    seed: int = 574749,
    account_count: int = 100,
    event_count: int = 20_000,
    duration_days: float = 30.0,
    fraud_rate: float = 0.02,
) -> dict[str, object]:
    if account_count < 2 or event_count < 20:
        raise ValueError("generation requires at least 2 accounts and 20 events")
    if duration_days <= 0 or not 0 <= fraud_rate < 1:
        raise ValueError("duration must be positive and fraud rate must be in [0, 1)")

    rng = random.Random(seed)
    accounts = []
    for index in range(account_count):
        user_id = stable_id(seed, "user", str(index))
        account_id = stable_id(seed, "account", str(index))
        age_days = rng.randint(1, 1_500)
        accounts.append({
            "userId": user_id,
            "accountId": account_id,
            "createdAt": (START - timedelta(days=age_days)).isoformat(),
            "initialBalance": 0,
            "typicalAmountMinor": rng.randint(1_000, 25_000),
        })

    fraud_count = round(event_count * fraud_rate)
    burst_rows = (fraud_count // 5 // 3) * 3
    burst_starts: list[int] = []
    occupied: set[int] = set()
    attempts = 0
    while len(burst_starts) * 3 < burst_rows and attempts < event_count * 20:
        attempts += 1
        start = rng.randrange(max(1, event_count - 2))
        block = set(range(start, start + 3))
        if block.isdisjoint(occupied):
            occupied.update(block)
            burst_starts.append(start)
    burst_rows = len(occupied)
    remaining = fraud_count - burst_rows
    ordinary_fraud = set(rng.sample([i for i in range(event_count) if i not in occupied], remaining)) if remaining else set()
    labels = [index in occupied or index in ordinary_fraud for index in range(event_count)]
    burst_indices = occupied

    # Gaps retain a meaningful event cadence while the complete sequence spans exactly
    # the configured duration. Velocity rows receive short gaps before normalization.
    gaps = [rng.randint(30, 900) for _ in range(event_count - 1)]
    for index in burst_indices:
        if index > 0:
            gaps[index - 1] = rng.randint(3, 12)
    total_seconds = duration_days * 86_400
    raw_total = sum(gaps) or 1
    elapsed = [0.0]
    for gap in gaps:
        elapsed.append(elapsed[-1] + gap * total_seconds / raw_total)

    history: dict[str, list[tuple[datetime, int, str]]] = defaultdict(list)
    output_rows = []
    outgoing_totals = defaultdict(int)
    for sequence in range(event_count):
        payer = rng.choice(accounts)
        at = START + timedelta(seconds=elapsed[sequence])
        payer_history = history[payer["userId"]]
        last_hour = at - timedelta(hours=1)
        last_day = at - timedelta(hours=24)
        last_30d = at - timedelta(days=30)
        recent = [entry for entry in payer_history if entry[0] >= last_30d]

        fraud = labels[sequence]
        if fraud and sequence in burst_indices:
            scenario = "velocity_burst"
        elif fraud and rng.random() < 0.5:
            scenario = "new_beneficiary_drain"
        elif fraud:
            scenario = "amount_spike"
        else:
            scenario = "legitimate"

        known_beneficiaries = {entry[2] for entry in recent}
        unseen_beneficiaries = [
            item for item in accounts
            if item["accountId"] != payer["accountId"] and item["accountId"] not in known_beneficiaries
        ]
        if scenario == "new_beneficiary_drain" and unseen_beneficiaries:
            payee = rng.choice(unseen_beneficiaries)
        elif scenario == "new_beneficiary_drain":
            scenario = "amount_spike"
            payee = rng.choice([item for item in accounts if item["accountId"] != payer["accountId"]])
        elif recent and rng.random() < 0.7:
            prior = rng.choice(recent)
            payee = next(item for item in accounts if item["accountId"] == prior[2])
        else:
            payee = rng.choice([item for item in accounts if item["accountId"] != payer["accountId"]])
        if payee["accountId"] == payer["accountId"]:
            payee = rng.choice([item for item in accounts if item["accountId"] != payer["accountId"]])

        same_beneficiary = [entry for entry in recent if entry[2] == payee["accountId"]]
        new_beneficiary = not same_beneficiary
        multiplier = rng.uniform(4.0, 9.0) if fraud and scenario != "velocity_burst" else 1.0
        amount = max(11, int(rng.lognormvariate(0, 0.45) * payer["typicalAmountMinor"] * multiplier))
        previous_amounts = [entry[1] for entry in recent]
        baseline = statistics.median(previous_amounts) if previous_amounts else 5_000
        previous = payer_history[-1][0] if payer_history else None
        features = {
            "amount_minor": amount,
            "account_age_days": (at - datetime.fromisoformat(payer["createdAt"].replace("Z", "+00:00"))).total_seconds() / 86_400,
            "outgoing_count_last_hour": sum(entry[0] >= last_hour for entry in payer_history),
            "outgoing_count_last_24h": sum(entry[0] >= last_day for entry in payer_history),
            "minutes_since_last_outgoing": min(43_200, int((at - previous).total_seconds() / 60)) if previous else 43_200,
            "is_new_beneficiary": new_beneficiary,
            "beneficiary_count_last_30d": len(same_beneficiary),
            "amount_vs_median_30d": round(amount / max(1, baseline), 8),
        }
        event = {
            "eventId": stable_id(seed, "event", str(sequence)),
            "payerUserId": payer["userId"],
            "payeeAccountId": payee["accountId"],
            "amount": amount,
        }
        output_rows.append({
            "event": event,
            "payerAccountId": payer["accountId"],
            "occurredAt": at.isoformat().replace("+00:00", "Z"),
            "featureSchemaVersion": FEATURE_SCHEMA_VERSION,
            "features": features,
            "isFraud": fraud,
            "scenario": scenario,
        })
        history[payer["userId"]].append((at, amount, payee["accountId"]))
        if not fraud:
            outgoing_totals[payer["accountId"]] += amount

    for account in accounts:
        # Every legitimate outgoing transfer in this replay can settle without a
        # negative balance. Fraud attempts remain recorded attempts and are rejected.
        account["initialBalance"] = outgoing_totals[account["accountId"]] + 100_000

    output.parent.mkdir(parents=True, exist_ok=True)
    with output.open("w", encoding="utf-8", newline="\n") as stream:
        for row in output_rows:
            stream.write(json.dumps(row, separators=(",", ":"), allow_nan=False) + "\n")
    accounts_path = output.with_suffix(".accounts.json")
    accounts_path.write_text(json.dumps({
        "generatorVersion": GENERATOR_VERSION,
        "seed": seed,
        "accounts": accounts,
    }, indent=2) + "\n", encoding="utf-8")
    achieved_rate = sum(labels) / event_count
    return {
        "path": str(output),
        "accountsPath": str(accounts_path),
        "accountCount": account_count,
        "eventCount": event_count,
        "fraudCount": sum(labels),
        "configuredFraudRate": fraud_rate,
        "achievedFraudRate": achieved_rate,
        "durationDays": duration_days,
        "firstTimestamp": output_rows[0]["occurredAt"],
        "lastTimestamp": output_rows[-1]["occurredAt"],
        "features": list(FEATURES),
        "seed": seed,
    }
