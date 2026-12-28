import json
from datetime import datetime, timezone
from pathlib import Path

import pandas as pd
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import (
    average_precision_score,
    confusion_matrix,
    precision_recall_curve,
    precision_score,
    recall_score,
)
from sklearn.preprocessing import StandardScaler


DATASET = Path("data/auronix_synthetic.jsonl")
OUTPUT = Path("data/fraud_model_candidate.json")

FEATURES = [
    "amount_minor",
    "account_age_days",
    "outgoing_count_last_hour",
    "outgoing_count_last_24h",
    "minutes_since_last_outgoing",
    "is_new_beneficiary",
    "beneficiary_count_last_30d",
    "amount_vs_median_30d",
]

# Meta didática para encaminhar casos suspeitos à revisão.
# Não é um limiar pronto para produção.
TARGET_RECALL = 0.90


def load_dataset() -> pd.DataFrame:
    rows = []

    with DATASET.open(encoding="utf-8") as file:
        for line in file:
            row = json.loads(line)
            rows.append({
                "occurredAt": row["occurredAt"],
                "isFraud": int(row["isFraud"]),
                **row["features"],
            })

    frame = pd.DataFrame(rows)
    frame["occurredAt"] = pd.to_datetime(frame["occurredAt"], utc=True)
    frame = frame.sort_values("occurredAt").reset_index(drop=True)

    missing = set(FEATURES + ["isFraud"]) - set(frame.columns)
    if missing:
        raise ValueError(f"Colunas ausentes no dataset: {sorted(missing)}")

    if frame["isFraud"].nunique() != 2:
        raise ValueError("O dataset precisa ter exemplos das duas classes.")

    return frame


def select_review_threshold(y_true, probabilities) -> float:
    precision, recall, thresholds = precision_recall_curve(
        y_true,
        probabilities,
        pos_label=1,
    )

    # precision e recall têm um item a mais que thresholds.
    valid = [
        (precision[i], thresholds[i])
        for i in range(len(thresholds))
        if recall[i] >= TARGET_RECALL
    ]

    if not valid:
        return 0.5

    # Entre os limiares que atingem o recall pedido, escolhe o de maior precisão.
    return float(max(valid)[1])


def main() -> None:
    frame = load_dataset()

    # Split temporal: dados mais recentes ficam para validação e teste.
    # Evita embaralhar eventos futuros para dentro do treino.
    n = len(frame)
    train_end = int(n * 0.70)
    validation_end = int(n * 0.85)

    train = frame.iloc[:train_end]
    validation = frame.iloc[train_end:validation_end]
    test = frame.iloc[validation_end:]

    X_train = train[FEATURES].astype(float)
    y_train = train["isFraud"]

    X_validation = validation[FEATURES].astype(float)
    y_validation = validation["isFraud"]

    X_test = test[FEATURES].astype(float)
    y_test = test["isFraud"]

    # Ajusta o scaler apenas com treino para não vazar informação dos períodos
    # de validação e teste.
    scaler = StandardScaler()
    X_train_scaled = scaler.fit_transform(X_train)
    X_validation_scaled = scaler.transform(X_validation)
    X_test_scaled = scaler.transform(X_test)

    model = LogisticRegression(
        class_weight="balanced",
        max_iter=1_000,
        random_state=42,
    )
    model.fit(X_train_scaled, y_train)

    validation_probabilities = model.predict_proba(X_validation_scaled)[:, 1]
    review_threshold = select_review_threshold(
        y_validation,
        validation_probabilities,
    )

    test_probabilities = model.predict_proba(X_test_scaled)[:, 1]
    test_predictions = (test_probabilities >= review_threshold).astype(int)

    metrics = {
        "averagePrecision": float(
            average_precision_score(y_test, test_probabilities)
        ),
        "reviewThreshold": review_threshold,
        "precisionAtReviewThreshold": float(
            precision_score(y_test, test_predictions, zero_division=0)
        ),
        "recallAtReviewThreshold": float(
            recall_score(y_test, test_predictions, zero_division=0)
        ),
        "confusionMatrixLabels0Then1": confusion_matrix(
            y_test,
            test_predictions,
            labels=[0, 1],
        ).tolist(),
        "trainRows": int(len(train)),
        "validationRows": int(len(validation)),
        "testRows": int(len(test)),
        "fraudRateTrain": float(y_train.mean()),
        "fraudRateValidation": float(y_validation.mean()),
        "fraudRateTest": float(y_test.mean()),
    }

    artifact = {
        "modelVersion": "fraud-logreg-v1",
        "algorithm": "logistic-regression",
        "featureSchemaVersion": 1,
        "features": FEATURES,
        "means": scaler.mean_.tolist(),
        "scales": scaler.scale_.tolist(),
        "coefficients": model.coef_[0].tolist(),
        "intercept": float(model.intercept_[0]),
        "reviewThreshold": review_threshold,
        "metrics": metrics,
        "createdAt": datetime.now(timezone.utc).isoformat(),
        "trainingData": {
            "source": str(DATASET),
            "label": "isFraud",
            "synthetic": True,
        },
    }

    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT.write_text(
        json.dumps(artifact, indent=2),
        encoding="utf-8",
    )

    print(json.dumps(metrics, indent=2))
    print(f"\nModelo candidato exportado para: {OUTPUT}")


if __name__ == "__main__":
    main()