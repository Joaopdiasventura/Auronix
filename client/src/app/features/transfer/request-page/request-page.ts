import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { NotificationEventType } from '../../../core/enums/notification/notification-event-type.enum';
import { TransferRequest } from '../../../core/models/transfer';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';
import { PageHeader } from '../../../shared/components/ui/page-header/page-header';
import { StatusChip } from '../../../shared/components/ui/status-chip/status-chip';
import { Skeleton } from '../../../shared/components/ui/skeleton/skeleton';
import { formatCurrency } from '../../../shared/utils/format-currency';
import { formatDateTime } from '../../../shared/utils/format-date-time';
import { httpErrorMessage } from '../../../shared/utils/http-error-message';
import { transferRequestStatusPresentation } from '../../../shared/view-models/transfer-request-status';

@Component({
  selector: 'app-transfer-request-page',
  imports: [PageHeader, RouterLink, Skeleton, StatusChip],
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

  protected readonly statusPresentation = computed(() =>
    transferRequestStatusPresentation(this.request()?.status),
  );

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
