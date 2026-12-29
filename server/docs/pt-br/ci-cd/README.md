# CI de validação

Os workflows executam testes Python, Java e Angular, builds locais de imagem, render Kustomize, validação/testes Terraform e Trivy. Eles não autenticam na AWS ou em Kubernetes externo, não publicam imagens, não enviam artefatos, não aplicam nem destroem infraestrutura.

```sh
bash server/scripts/validate-k8s-offline.sh
bash server/scripts/validate-terraform.sh
```

O workflow raiz valida os módulos Python, Java/PostgreSQL, Angular e infraestrutura. O workflow do servidor também valida o servidor e as duas roots Terraform. Kind é uma validação local opt-in; o preflight AWS também é manual e somente leitura.
