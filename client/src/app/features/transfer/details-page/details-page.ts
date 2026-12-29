import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { Transfer } from '../../../core/models/transfer';
import { AuthService } from '../../../core/services/auth/auth.service';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';
import { PageHeader } from '../../../shared/components/ui/page-header/page-header';
import { StatusChip } from '../../../shared/components/ui/status-chip/status-chip';
import { Skeleton } from '../../../shared/components/ui/skeleton/skeleton';
import { formatCurrency } from '../../../shared/utils/format-currency';
import { formatDateTime } from '../../../shared/utils/format-date-time';
import { httpErrorMessage } from '../../../shared/utils/http-error-message';

@Component({
  selector: 'app-transfer-details-page',
  imports: [PageHeader, RouterLink, Skeleton, StatusChip],
  templateUrl: './details-page.html',
  styleUrl: './details-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TransferDetailsPage {
  protected readonly errorMessage = signal<string | null>(null);
  protected readonly isLoading = signal(true);
  protected readonly transfer = signal<Transfer | null>(null);
  protected readonly transferId = inject(ActivatedRoute).snapshot.paramMap.get('id') || '';

  private readonly authService = inject(AuthService);
  private readonly notificationService = inject(NotificationService);
  private readonly transferService = inject(TransferService);

  protected readonly amountLabel = computed(() => {
    const transfer = this.transfer();
    if (!transfer) return '';

    const sign = this.isOutgoingTransfer(transfer) ? '- ' : '+ ';
    return sign + formatCurrency(transfer.amount);
  });
  protected readonly shouldShowSkeleton = computed(
    () => this.isLoading() && this.transfer() == null,
  );

  public constructor() {
    this.loadTransfer();

    this.notificationService
      .connect()
      .pipe(takeUntilDestroyed())
      .subscribe((event) => {
        if (
          event.type == 'transaction.completed' &&
          event.data.transactionId == this.transferId
        ) {
          this.loadTransfer(false);
        }
      });
  }

  protected formatDate(value: string | null): string {
    if (!value) return 'Aguardando processamento';
    return formatDateTime(value);
  }

  protected isOutgoingTransfer(transfer: Transfer): boolean {
    return transfer.payer.id == this.authService.account()?.id;
  }

  protected resolveDescription(transfer: Transfer): string {
    return this.isOutgoingTransfer(transfer) ? 'Transferência enviada' : 'Transferência recebida';
  }

  private loadTransfer(showLoading = true): void {
    if (showLoading) this.isLoading.set(true);
    this.errorMessage.set(null);

    this.transferService.findById(this.transferId).subscribe({
      next: (transfer) => {
        this.transfer.set(transfer);
        this.isLoading.set(false);
      },
      error: ({ error }) => {
        this.errorMessage.set(httpErrorMessage(error, 'Não foi possível carregar esta transferência'));
        this.isLoading.set(false);
      },
    });
  }
}
