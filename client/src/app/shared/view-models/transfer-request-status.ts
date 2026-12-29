import { TransferRequestStatus } from '../../core/models/transfer';

export interface TransferRequestStatusPresentation {
  description: string;
  label: string;
  tone: 'danger' | 'info' | 'success' | 'warning';
}

export const TRANSFER_REQUEST_STATUS_PRESENTATION: Record<
  TransferRequestStatus,
  TransferRequestStatusPresentation
> = {
  PENDING_EVALUATION: {
    label: 'Transferência em processamento',
    description: 'Estamos conferindo os dados. Você não precisa fazer nada agora.',
    tone: 'info',
  },
  UNDER_REVIEW: {
    label: 'Confirme esta transferência',
    description:
      'Confira o valor e o destinatário. Se você iniciou esta transferência, confirme para continuar.',
    tone: 'warning',
  },
  AUTHORIZED_FOR_SETTLEMENT: {
    label: 'Confirmação recebida',
    description: 'Recebemos sua confirmação e estamos concluindo a transferência.',
    tone: 'info',
  },
  COMPLETED: {
    label: 'Transferência concluída',
    description: 'O valor foi enviado e o saldo foi atualizado.',
    tone: 'success',
  },
  REJECTED: {
    label: 'Transferência não concluída',
    description: 'A transferência não foi concluída. Confira seu extrato ou tente novamente.',
    tone: 'danger',
  },
  TECHNICAL_FAILURE: {
    label: 'Não foi possível concluir agora',
    description: 'Tente novamente mais tarde. Se precisar, fale com o suporte.',
    tone: 'danger',
  },
};

export function transferRequestStatusPresentation(
  status: TransferRequestStatus | null | undefined,
): TransferRequestStatusPresentation | null {
  return status ? TRANSFER_REQUEST_STATUS_PRESENTATION[status] : null;
}
