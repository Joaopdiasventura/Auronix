import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { Transfer } from '../../../core/models/transfer';
import { AuthService } from '../../../core/services/auth/auth.service';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';
import { EmptyState } from '../../../shared/components/ui/empty-state/empty-state';
import { PageHeader } from '../../../shared/components/ui/page-header/page-header';
import { Skeleton } from '../../../shared/components/ui/skeleton/skeleton';
import { SkeletonListRow } from '../../../shared/components/ui/skeleton/skeleton-list-row';
import { formatCurrency } from '../../../shared/utils/format-currency';
import { formatDateTime } from '../../../shared/utils/format-date-time';
import { httpErrorMessage } from '../../../shared/utils/http-error-message';
import { TransferReviewTabs } from '../review-tabs/review-tabs';

@Component({
  selector: 'app-transfer-list-page',
  imports: [
    EmptyState,
    PageHeader,
    RouterLink,
    Skeleton,
    SkeletonListRow,
    TransferReviewTabs,
  ],
  templateUrl: './list-page.html',
  styleUrl: './list-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TransferListPage {
  private readonly pageSize = 8;
  private readonly authService = inject(AuthService);
  private readonly notificationService = inject(NotificationService);
  private readonly transferService = inject(TransferService);

  protected readonly errorMessage = signal<string | null>(null);
  protected readonly isLoading = signal(true);
  protected readonly page = signal(0);
  protected readonly totalPages = signal(0);
  protected readonly transfers = signal<Transfer[]>([]);

  protected readonly hasNextPage = computed(() => this.page() + 1 < this.totalPages());
  protected readonly hasPreviousPage = computed(() => this.page() > 0);
  protected readonly hasTransfers = computed(() => this.transfers().length > 0);
  protected readonly historySkeletonItems = Array.from(
    { length: this.pageSize },
    (_, index) => index,
  );
  protected readonly shouldShowSkeleton = computed(
    () => this.isLoading() && this.transfers().length == 0,
  );

  public constructor() {
    this.loadTransfers();

    this.notificationService
      .connect()
      .pipe(takeUntilDestroyed())
      .subscribe(() => this.loadTransfers(false));
  }

  public goToNextPage(): void {
    if (!this.hasNextPage()) return;

    this.page.update((value) => value + 1);
    this.loadTransfers();
  }

  public goToPreviousPage(): void {
    if (!this.hasPreviousPage()) return;

    this.page.update((value) => value - 1);
    this.loadTransfers();
  }

  protected formatAmount(transfer: Transfer): string {
    const sign = this.isOutgoingTransfer(transfer) ? '- ' : '+ ';
    return sign + formatCurrency(transfer.amount);
  }

  protected formatCompletedAt(transfer: Transfer): string {
    return formatDateTime(transfer.createdAt);
  }

  protected isOutgoingTransfer(transfer: Transfer): boolean {
    return transfer.payer.id == this.authService.account()?.id;
  }

  protected resolveCounterparty(transfer: Transfer): string {
    if (this.isOutgoingTransfer(transfer)) {
      return `Pago para ${transfer.payee.name || 'Conta protegida'}`;
    }

    return `Recebido de ${transfer.payer.name || 'Conta protegida'}`;
  }

  protected resolveDescription(transfer: Transfer): string {
    return this.isOutgoingTransfer(transfer) ? 'Transferência enviada' : 'Transferência recebida';
  }

  protected resolveNature(transfer: Transfer): string {
    return this.isOutgoingTransfer(transfer) ? 'Saída' : 'Entrada';
  }

  private loadTransfers(showLoading = true): void {
    if (showLoading) this.isLoading.set(true);
    this.errorMessage.set(null);

    this.transferService
      .findMany(this.page(), this.pageSize)
      .subscribe({
        next: ({ content, totalPages }) => {
          this.transfers.set(content);
          this.totalPages.set(totalPages);
          this.isLoading.set(false);
        },
        error: ({ error }) => {
          this.errorMessage.set(
            httpErrorMessage(error, 'Não foi possível carregar suas transferências'),
          );
          this.isLoading.set(false);
        },
      });
  }
}
