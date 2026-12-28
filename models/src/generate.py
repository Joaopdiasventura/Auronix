import json
import random
import statistics
import uuid
from collections import defaultdict
from datetime import datetime, timedelta, timezone
from pathlib import Path


SEED = 574749
ACCOUNT_COUNT = 100
EVENT_COUNT = 20_000
FRAUD_RATE = 0.02
OUTPUT = Path("data/auronix_synthetic.jsonl")

# ID estável por seed: rodar com a mesma configuração reproduz o mesmo dataset.
NAMESPACE = uuid.NAMESPACE_URL


def stable_id(kind: str, value: str) -> str:
    return str(uuid.uuid5(NAMESPACE, f"auronix-synthetic:{SEED}:{kind}:{value}"))


def money_amount(rng: random.Random, typical_amount: int, multiplier: float = 1.0) -> int:
    # Valores inteiros em centavos; mínimo compatível com o CreateTransferDto.
    amount = int(rng.lognormvariate(0, 0.45) * typical_amount * multiplier)
    return max(11, amount)


def main() -> None:
    rng = random.Random(SEED)
    start = datetime(2026, 1, 1, tzinfo=timezone.utc)

    accounts = []
    for index in range(ACCOUNT_COUNT):
        accounts.append({
            "user_id": stable_id("user", str(index)),
            "account_id": stable_id("account", str(index)),
            "age_days": rng.randint(1, 1_500),
            # Perfil interno do simulador. Não é enviado no evento nem usado
            # diretamente como feature: ele define o padrão de valores da conta.
            "typical_amount": rng.randint(1_000, 25_000),
        })

    # Tentativas anteriores por pagador: horário, valor e conta de destino.
    history = defaultdict(list)
    output_rows = []
    current_time = start
    sequence = 0

    def emit(
        payer: dict,
        *,
        fraud: bool,
        scenario: str,
        forced_payee: dict | None = None,
        burst: bool = False,
    ) -> None:
        nonlocal current_time, sequence

        gap_seconds = rng.randint(10, 90) if burst else rng.randint(30, 900)
        current_time += timedelta(seconds=gap_seconds)

        payer_history = history[payer["user_id"]]
        cutoff_30d = current_time - timedelta(days=30)
        recent = [entry for entry in payer_history if entry["at"] >= cutoff_30d]
        last_hour = current_time - timedelta(hours=1)
        last_day = current_time - timedelta(hours=24)

        if forced_payee:
            payee = forced_payee
        elif recent and rng.random() < 0.70:
            # Reutiliza um beneficiário conhecido em parte das operações normais.
            previous = rng.choice(recent)
            payee = next(
                account for account in accounts
                if account["account_id"] == previous["payee_account_id"]
            )
        else:
            candidates = [a for a in accounts if a["account_id"] != payer["account_id"]]
            payee = rng.choice(candidates)

        # Evita transferência para a própria conta.
        if payee["account_id"] == payer["account_id"]:
            payee = rng.choice([a for a in accounts if a["account_id"] != payer["account_id"]])

        beneficiary_history = [
            entry for entry in recent
            if entry["payee_account_id"] == payee["account_id"]
        ]
        is_new_beneficiary = len(beneficiary_history) == 0

        if fraud and scenario == "new_beneficiary_drain":
            # Tentativa de retirar um valor fora do padrão para um destino novo.
            payee = rng.choice([
                a for a in accounts
                if a["account_id"] not in {
                    entry["payee_account_id"] for entry in recent
                }
                and a["account_id"] != payer["account_id"]
            ])
            beneficiary_history = []
            is_new_beneficiary = True
            amount = money_amount(rng, payer["typical_amount"], rng.uniform(4.0, 9.0))
        elif fraud and scenario == "amount_spike":
            amount = money_amount(rng, payer["typical_amount"], rng.uniform(4.0, 9.0))
        else:
            amount = money_amount(rng, payer["typical_amount"])

        previous_amounts = [entry["amount"] for entry in recent]
        # Fallback explícito para contas sem histórico. O Java terá de usar
        # a mesma regra ao montar essa feature em produção.
        baseline = statistics.median(previous_amounts) if previous_amounts else 5_000

        features = {
            "amount_minor": amount,
            "account_age_days": payer["age_days"],
            "outgoing_count_last_hour": sum(entry["at"] >= last_hour for entry in recent),
            "outgoing_count_last_24h": sum(entry["at"] >= last_day for entry in recent),
            "minutes_since_last_outgoing": (
                min(30 * 24 * 60, int((current_time - payer_history[-1]["at"]).total_seconds() / 60))
                if payer_history else 30 * 24 * 60
            ),
            "is_new_beneficiary": is_new_beneficiary,
            "beneficiary_count_last_30d": len(beneficiary_history),
            "amount_vs_median_30d": round(amount / max(1, baseline), 4),
        }

        event = {
            "eventId": stable_id("event", str(sequence)),
            "payerUserId": payer["user_id"],
            "payeeAccountId": payee["account_id"],
            "amount": amount,
        }

        output_rows.append({
            "event": event,
            # O evento Java não tem timestamp. Este campo é metadado do dataset;
            # no app, use o horário gravado pelo servidor.
            "occurredAt": current_time.isoformat(),
            "features": features,
            "isFraud": fraud,
            # Rótulo explicativo para análise. Nunca passe isso ao modelo.
            "scenario": scenario,
        })

        # Conta tentativas anteriores, não só liquidações. Isso permite simular
        # velocidade de tentativas mesmo quando uma fraude seria recusada.
        payer_history.append({
            "at": current_time,
            "amount": amount,
            "payee_account_id": payee["account_id"],
        })
        sequence += 1

    while len(output_rows) < EVENT_COUNT:
        if rng.random() < FRAUD_RATE:
            scenario = rng.choice([
                "new_beneficiary_drain",
                "amount_spike",
                "velocity_burst",
            ])
            payer = rng.choice(accounts)

            if scenario == "velocity_burst":
                # Três tentativas próximas do mesmo pagador. As features das
                # últimas tentativas refletem as anteriores.
                for _ in range(min(3, EVENT_COUNT - len(output_rows))):
                    emit(
                        payer,
                        fraud=True,
                        scenario=scenario,
                        burst=True,
                    )
            else:
                emit(payer, fraud=True, scenario=scenario)
        else:
            payer = rng.choice(accounts)
            emit(payer, fraud=False, scenario="legitimate")

    OUTPUT.parent.mkdir(parents=True, exist_ok=True)
    with OUTPUT.open("w", encoding="utf-8") as file:
        for row in output_rows:
            file.write(json.dumps(row, separators=(",", ":")) + "\n")

    fraud_count = sum(row["isFraud"] for row in output_rows)
    print(f"Arquivo: {OUTPUT}")
    print(f"Eventos: {len(output_rows)}")
    print(f"Fraudes sintéticas: {fraud_count} ({fraud_count / len(output_rows):.2%})")


if __name__ == "__main__":
    main()