import { describe, expect, it } from 'vitest';
import { TRANSFER_REQUEST_STATUS_PRESENTATION, transferRequestStatusPresentation } from './transfer-request-status';

describe('transfer request status presentation', () => {
  it('uses customer-facing labels, descriptions, and tones for every status', () => {
    expect(TRANSFER_REQUEST_STATUS_PRESENTATION).toMatchObject({
      PENDING_EVALUATION: {
        label: 'Transferência em processamento',
        tone: 'info',
      },
      UNDER_REVIEW: {
        label: 'Confirme esta transferência',
        tone: 'warning',
      },
      AUTHORIZED_FOR_SETTLEMENT: {
        label: 'Confirmação recebida',
        tone: 'info',
      },
      COMPLETED: {
        label: 'Transferência concluída',
        tone: 'success',
      },
      REJECTED: {
        label: 'Transferência não concluída',
        tone: 'danger',
      },
      TECHNICAL_FAILURE: {
        label: 'Não foi possível concluir agora',
        tone: 'danger',
      },
    });

    expect(Object.values(TRANSFER_REQUEST_STATUS_PRESENTATION).every(({ description }) => !!description)).toBe(true);
  });

  it('returns no presentation before a status is available', () => {
    expect(transferRequestStatusPresentation(undefined)).toBeNull();
  });
});
