import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink, RouterLinkActive } from '@angular/router';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';

@Component({
  selector: 'app-transfer-review-tabs',
  imports: [RouterLink, RouterLinkActive],
  template: `
    <nav class="transfer-tabs" aria-label="Transferências">
      <a
        routerLink="/transfer"
        routerLinkActive="transfer-tabs__link--active"
        [routerLinkActiveOptions]="{ exact: true }"
        ariaCurrentWhenActive="page"
      >
        Extrato
      </a>
      <a
        routerLink="/transfer/review"
        routerLinkActive="transfer-tabs__link--active"
        ariaCurrentWhenActive="page"
      >
        Em revisão
        @if (reviewCount() > 0) {
          <span class="transfer-tabs__count" [attr.aria-label]="reviewCount() + ' transferências aguardando confirmação'">
            {{ reviewCount() }}
          </span>
        }
      </a>
    </nav>
  `,
  styles: `
    :host { display: block; }
    .transfer-tabs {
      display: flex;
      flex-wrap: wrap;
      gap: 0.5rem;
      margin: 0 0 var(--panel-gap);
      padding: 0.35rem;
      width: fit-content;
      border: 1px solid var(--color-stroke);
      border-radius: var(--radius-pill);
      background: var(--color-surface-1);
    }
    .transfer-tabs a {
      display: inline-flex;
      align-items: center;
      gap: 0.5rem;
      min-height: 2.5rem;
      padding: 0.5rem 1rem;
      border-radius: var(--radius-pill);
      color: var(--color-text-muted);
      font-weight: 650;
      text-decoration: none;
    }
    .transfer-tabs a:hover { color: var(--color-text); }
    .transfer-tabs a:focus-visible { outline: 3px solid var(--color-brand-strong); outline-offset: 2px; }
    .transfer-tabs .transfer-tabs__link--active {
      color: var(--color-text);
      background: var(--color-surface-3);
    }
    .transfer-tabs__count {
      display: inline-grid;
      min-width: 1.4rem;
      height: 1.4rem;
      place-items: center;
      border-radius: 50%;
      background: var(--color-brand);
      color: var(--color-canvas);
      font-size: 0.75rem;
      line-height: 1;
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TransferReviewTabs {
  private readonly transferService = inject(TransferService);
  private readonly notificationService = inject(NotificationService);
  protected readonly reviewCount = signal(0);

  public constructor() {
    this.loadCount();
    this.notificationService
      .connect()
      .pipe(takeUntilDestroyed())
      .subscribe(() => this.loadCount());
  }

  private loadCount(): void {
    this.transferService.findReviewRequests(0, 1).subscribe({
      next: ({ totalElements }) => this.reviewCount.set(totalElements),
      error: () => this.reviewCount.set(0),
    });
  }
}
