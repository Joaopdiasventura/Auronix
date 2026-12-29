import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { NotificationEventType } from '../../../core/enums/notification/notification-event-type.enum';
import { TransferRequest } from '../../../core/models/transfer';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';
import { PageHeader } from '../../../shared/components/ui/page-header/page-header';
import { Skeleton } from '../../../shared/components/ui/skeleton/skeleton';
import { formatCurrency } from '../../../shared/utils/format-currency';
import { formatDateTime } from '../../../shared/utils/format-date-time';
import { httpErrorMessage } from '../../../shared/utils/http-error-message';

@Component({
  selector: 'app-transfer-request-page',
  imports: [PageHeader, RouterLink, Skeleton],
  templateUrl: './request-page.html',
  styleUrl: './request-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TransferRequestPage {
  protected readonly errorMessage = signal<string | null>(null);
  protected readonly isLoading = signal(true);
  protected readonly request = signal<TransferRequest | null>(null);
  protected readonly requestId = inject(ActivatedRoute).snapshot.paramMap.get('id') || '';

  private readonly notificationService = inject(NotificationService);
  private readonly transferService = inject(TransferService);

  protected readonly statusLabel = computed(() => {
    switch (this.request()?.status) {
      case 'PENDING_EVALUATION': return 'Avaliação pendente';
      case 'UNDER_REVIEW': return 'Em análise';
      case 'AUTHORIZED_FOR_SETTLEMENT': return 'Autorizada, em processamento';
      case 'REJECTED': return 'Recusada';
      case 'COMPLETED': return 'Concluída';
      case 'TECHNICAL_FAILURE': return 'Processamento indisponível';
      default: return 'Carregando estado';
    }
  });
  protected readonly statusDescription = computed(() => {
    switch (this.request()?.status) {
      case 'PENDING_EVALUATION': return 'Estamos avaliando a solicitação antes de movimentar os saldos.';
      case 'UNDER_REVIEW': return 'A solicitação está em análise. Os saldos ainda não foram movimentados.';
      case 'AUTHORIZED_FOR_SETTLEMENT': return 'A confirmação foi recebida. A transferência ainda será validada e liquidada pelo servidor.';
      case 'REJECTED': return 'A solicitação não foi concluída. Consulte o extrato ou tente novamente mais tarde.';
      case 'COMPLETED': return 'A transferência foi liquidada e os saldos foram atualizados.';
      case 'TECHNICAL_FAILURE': return 'Não foi possível processar agora. Faça uma nova tentativa ou fale com o suporte.';
      default: return 'Buscando a atualização mais recente da transferência.';
    }
  });

  public constructor() {
    this.load();
    this.notificationService.connect().pipe(takeUntilDestroyed()).subscribe((event) => {
      if (event.type != NotificationEventType.TransferRequestUpdated || event.data.requestId != this.requestId) return;
      this.load(false);
    });
  }

  protected formatAmount(amount: number): string {
    return formatCurrency(amount);
  }

  protected formatDate(value: string): string {
    return formatDateTime(value);
  }

  private load(showLoading = true): void {
    if (showLoading) this.isLoading.set(true);
    this.errorMessage.set(null);
    this.transferService.findRequest(this.requestId).subscribe({
      next: (request) => {
        this.request.set(request);
        this.isLoading.set(false);
      },
      error: ({ error }) => {
        this.errorMessage.set(httpErrorMessage(error, 'Não foi possível carregar esta transferência'));
        this.isLoading.set(false);
      },
    });
  }
}
