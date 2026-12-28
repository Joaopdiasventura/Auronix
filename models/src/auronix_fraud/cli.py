from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from .evaluate import evaluate_artifact
from .registry import promote_candidate, publish_candidate
from .simulator import generate_dataset
from .train import train
from .validation import validate_jsonl


def parser() -> argparse.ArgumentParser:
    root = argparse.ArgumentParser(prog="auronix-fraud", description="Offline synthetic fraud model jobs")
    commands = root.add_subparsers(dest="command", required=True)
    generate = commands.add_parser("generate", help="generate a reproducible JSONL training dataset")
    generate.add_argument("--output", type=Path, default=Path("data/auronix_synthetic.jsonl"))
    generate.add_argument("--seed", type=int, default=574749)
    generate.add_argument("--accounts", type=int, default=100)
    generate.add_argument("--events", type=int, default=20_000)
    generate.add_argument("--duration-days", type=float, default=30.0)
    generate.add_argument("--fraud-rate", type=float, default=0.02)
    validate = commands.add_parser("validate", help="validate every JSONL record and write a rejection report")
    validate.add_argument("dataset", type=Path)
    validate.add_argument("--report", type=Path)
    fit = commands.add_parser("train", help="fit, evaluate, and write a versioned candidate artifact")
    fit.add_argument("dataset", type=Path)
    fit.add_argument("--output", type=Path, default=Path("data/fraud_model_candidate.json"))
    fit.add_argument("--seed", type=int, default=42)
    fit.add_argument("--target-recall", type=float, default=0.90)
    fit.add_argument("--max-review-rate", type=float, default=0.20)
    fit.add_argument("--min-class-examples", type=int, default=2)
    evaluate = commands.add_parser("evaluate", help="show the final test metrics from a candidate artifact")
    evaluate.add_argument("dataset", type=Path)
    evaluate.add_argument("artifact", type=Path)
    publish = commands.add_parser("publish", help="publish an inactive candidate model to PostgreSQL")
    publish.add_argument("artifact", type=Path)
    promote = commands.add_parser("promote", help="atomically activate a published model version")
    promote.add_argument("version")
    promote.add_argument("--actor", required=True)
    promote.add_argument("--reason", required=True)
    return root


def main() -> None:
    args = parser().parse_args()
    try:
        if args.command == "generate":
            result = generate_dataset(args.output, seed=args.seed, account_count=args.accounts, event_count=args.events, duration_days=args.duration_days, fraud_rate=args.fraud_rate)
        elif args.command == "validate":
            result = validate_jsonl(args.dataset)
            report_path = args.report or args.dataset.with_suffix(".validation.json")
            report_path.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
            result["reportPath"] = str(report_path)
            if result["rejected"]:
                print(json.dumps(result, indent=2))
                raise SystemExit(2)
        elif args.command == "train":
            result = train(args.dataset, args.output, seed=args.seed, target_recall=args.target_recall, max_review_rate=args.max_review_rate, min_class_examples=args.min_class_examples)
        elif args.command == "evaluate":
            result = evaluate_artifact(args.dataset, json.loads(args.artifact.read_text(encoding="utf-8")))
        elif args.command == "publish":
            result = publish_candidate(args.artifact)
        else:
            promote_candidate(args.version, args.actor, args.reason)
            result = {"modelVersion": args.version, "promoted": True}
        print(json.dumps(result, indent=2, allow_nan=False))
    except Exception as error:
        print(f"error: {error}", file=sys.stderr)
        raise SystemExit(1) from error


if __name__ == "__main__":
    main()
