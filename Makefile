.PHONY: up down logs fraud-model clean-local-volumes check-local

up:
	docker compose up -d --build --wait

down:
	docker compose down

logs:
	docker compose logs -f --tail=200

fraud-model:
	./scripts/bootstrap-fraud-model.sh

check-local:
	./scripts/check-local-dev.sh

clean-local-volumes:
	docker compose down --volumes --remove-orphans
