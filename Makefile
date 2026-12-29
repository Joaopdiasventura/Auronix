.PHONY: up down logs fraud-model clean-local-volumes check-local validate validate-k8s validate-terraform validate-kind aws-preflight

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

validate:
	bash ./server/scripts/validate-all.sh --skip-compose

validate-k8s:
	bash ./server/scripts/validate-k8s-offline.sh

validate-terraform:
	bash ./server/scripts/validate-terraform.sh

validate-kind:
	bash ./server/scripts/validate-k8s-kind.sh

aws-preflight:
	bash ./server/scripts/validate-aws.sh

clean-local-volumes:
	docker compose down --volumes --remove-orphans
