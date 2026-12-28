from __future__ import annotations

import json
from datetime import datetime
from pathlib import Path
from typing import Any

import numpy as np

from .contracts import FEATURES
from .validation import validate_jsonl


def load_dataset(path: Path, *, min_class_examples: int = 2) -> dict[str, Any]:
    report = validate_jsonl(path)
    if report["rejected"]:
        raise ValueError(f"dataset has {report['rejected']} invalid records; inspect validation report before training")
    rows = [json.loads(line) for line in path.read_text(encoding="utf-8").splitlines() if line.strip()]
    if len(rows) != report["accepted"]:
        raise ValueError("validated row count changed while reading dataset")
    timestamps = np.array([datetime.fromisoformat(row["occurredAt"].replace("Z", "+00:00")).timestamp() for row in rows])
    features = np.array([[float(row["features"][name]) for name in FEATURES] for row in rows], dtype=np.float64)
    labels = np.array([int(row["isFraud"]) for row in rows], dtype=np.int64)
    if len(set(labels.tolist())) != 2:
        raise ValueError("dataset must contain both classes")
    train_end = int(len(rows) * 0.70)
    validation_end = int(len(rows) * 0.85)
    splits = {
        "train": slice(0, train_end),
        "validation": slice(train_end, validation_end),
        "test": slice(validation_end, len(rows)),
    }
    for name, section in splits.items():
        split_labels = labels[section]
        if len(split_labels) < min_class_examples or set(split_labels.tolist()) != {0, 1} or min(np.bincount(split_labels, minlength=2)) < min_class_examples:
            raise ValueError(f"{name} split needs at least {min_class_examples} examples of each class")
    return {
        "rows": rows,
        "timestamps": timestamps,
        "features": features,
        "labels": labels,
        "splits": splits,
        "scenarios": np.array([row["scenario"] for row in rows]),
    }
