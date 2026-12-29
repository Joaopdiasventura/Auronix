import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';
import { EmptyState } from '../../../shared/components/ui/empty-state/empty-state';
import { PageHeader } from '../../../shared/components/ui/page-header/page-header';
import { SkeletonListRow } from '../../../shared/components/ui/skeleton/skeleton-list-row';
import { formatCurrency } from '../../../shared/utils/format-currency';
import { formatDateTime } from '../../../shared/utils/format-date-time';
import { httpErrorMessage } from '../../../shared/utils/http-error-message';
import { TransferRequest } from '../../../core/models/transfer';
import { TransferReviewTabs } from '../review-tabs/review-tabs';
import { StatusChip } from '../../../shared/components/ui/status-chip/status-chip';
import {
  TransferRequestStatusPresentation,
  transferRequestStatusPresentation,
} from '../../../shared/view-models/transfer-request-status';

@Component({
  selector: 'app-transfer-review-list-page',
  imports: [EmptyState, PageHeader, RouterLink, SkeletonListRow, StatusChip, TransferReviewTabs],
  templateUrl: './review-list-page.html',
  styleUrl: './review-list-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TransferReviewListPage {
  private readonly pageSize = 10;
  private readonly transferService = inject(TransferService);
  private readonly notificationService = inject(NotificationService);

  protected readonly errorMessage = signal<string | null>(null);
  protected readonly isLoading = signal(true);
  protected readonly page = signal(0);
  protected readonly totalPages = signal(0);
  protected readonly requests = signal<TransferRequest[]>([]);
  protected readonly hasRequests = computed(() => this.requests().length > 0);
  protected readonly hasNextPage = computed(() => this.page() + 1 < this.totalPages());
  protected readonly hasPreviousPage = computed(() => this.page() > 0);
  protected readonly skeletonRows = Array.from({ length: 5 }, (_, index) => index);

  public constructor() {
    this.loadRequests();
    this.notificationService
      .connect()
      .pipe(takeUntilDestroyed())
      .subscribe(() => this.loadRequests(false));
  }

  protected formatAmount(amount: number): string {
    return formatCurrency(amount);
  }

  protected formatDate(value: string): string {
    return formatDateTime(value);
  }

  protected statusPresentation(request: TransferRequest): TransferRequestStatusPresentation | null {
    return transferRequestStatusPresentation(request.status);
  }

  public goToNextPage(): void {
    if (!this.hasNextPage()) return;
    this.page.update((value) => value + 1);
    this.loadRequests();
  }

  public goToPreviousPage(): void {
    if (!this.hasPreviousPage()) return;
    this.page.update((value) => value - 1);
    this.loadRequests();
  }

  public retry(): void {
    this.loadRequests();
  }

  private loadRequests(showLoading = true): void {
    if (showLoading) this.isLoading.set(true);
    this.errorMessage.set(null);
    this.transferService.findReviewRequests(this.page(), this.pageSize).subscribe({
      next: ({ content, totalPages }) => {
        this.requests.set(content);
        this.totalPages.set(totalPages);
        this.isLoading.set(false);
      },
      error: ({ error }) => {
        this.errorMessage.set(httpErrorMessage(error, 'Não foi possível carregar as transferências em revisão.'));
        this.isLoading.set(false);
      },
    });
  }
}
