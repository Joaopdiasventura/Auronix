import { HttpErrorResponse } from '@angular/common/http';
import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { NotificationEventType } from '../../../core/enums/notification/notification-event-type.enum';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';
import { WebAuthnService } from '../../../core/services/webauthn/webauthn.service';
import { WebAuthnBrowserService } from '../../../core/services/webauthn/webauthn-browser.service';
import { TransferRequest } from '../../../core/models/transfer';
import { PageHeader } from '../../../shared/components/ui/page-header/page-header';
import { StatusChip } from '../../../shared/components/ui/status-chip/status-chip';
import { formatCurrency } from '../../../shared/utils/format-currency';
import { formatDateTime } from '../../../shared/utils/format-date-time';
import { httpErrorMessage } from '../../../shared/utils/http-error-message';
import { TransferReviewTabs } from '../review-tabs/review-tabs';

@Component({
  selector: 'app-transfer-review-details-page',
  imports: [PageHeader, RouterLink, StatusChip, TransferReviewTabs],
  templateUrl: './review-details-page.html',
  styleUrl: './review-details-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
})
export class TransferReviewDetailsPage {
  private readonly route = inject(ActivatedRoute);
  private readonly transferService = inject(TransferService);
  private readonly webAuthnService = inject(WebAuthnService);
  private readonly webAuthnBrowser = inject(WebAuthnBrowserService);
  private readonly notificationService = inject(NotificationService);
  private readonly requestId = this.route.snapshot.paramMap.get('requestId') ?? '';

  protected readonly request = signal<TransferRequest | null>(null);
  protected readonly credentialsAvailable = signal(false);
  protected readonly isLoading = signal(true);
  protected readonly isAuthorizing = signal(false);
  protected readonly errorMessage = signal<string | null>(null);
  protected readonly actionMessage = signal<string | null>(null);
  protected readonly statusTone = computed(() => {
    switch (this.request()?.status) {
      case 'COMPLETED': return 'success';
      case 'REJECTED':
      case 'TECHNICAL_FAILURE': return 'danger';
      case 'UNDER_REVIEW': return 'warning';
      default: return 'info';
    }
  });
  protected readonly statusLabel = computed(() => {
    switch (this.request()?.status) {
      case 'PENDING_EVALUATION': return 'Em avaliação';
      case 'UNDER_REVIEW': return 'Em revisão';
      case 'AUTHORIZED_FOR_SETTLEMENT': return 'Autorizada · processamento';
      case 'REJECTED': return 'Não concluída';
      case 'COMPLETED': return 'Concluída';
      case 'TECHNICAL_FAILURE': return 'Falha no processamento';
      default: return 'Carregando';
    }
  });
  protected readonly isUnderReview = computed(() => this.request()?.status === 'UNDER_REVIEW');

  public constructor() {
    this.loadRequest();
    this.loadCredentials();
    this.notificationService
      .connect()
      .pipe(takeUntilDestroyed())
      .subscribe((event) => {
        if (event.type === NotificationEventType.TransferRequestUpdated && event.data.requestId === this.requestId)
          this.loadRequest(false);
      });
  }

  protected formatAmount(amount: number): string {
    return formatCurrency(amount);
  }

  protected formatDate(value: string): string {
    return formatDateTime(value);
  }

  public retry(): void {
    this.loadRequest();
    this.loadCredentials();
  }

  public async authorize(): Promise<void> {
    if (this.isAuthorizing() || !this.isUnderReview()) return;
    this.errorMessage.set(null);
    this.actionMessage.set(null);

    if (!this.webAuthnBrowser.supportsWebAuthn()) {
      this.errorMessage.set(
        'Este navegador precisa oferecer WebAuthn e estar em um contexto seguro (HTTPS ou localhost) para confirmar a transferência.',
      );
      return;
    }
    if (!this.credentialsAvailable()) {
      this.errorMessage.set('Cadastre uma chave de acesso no perfil antes de continuar. Não há outra forma de confirmar esta solicitação.');
      return;
    }

    this.isAuthorizing.set(true);
    try {
      const options = await firstValueFrom(this.webAuthnService.authenticationOptions(this.requestId));
      const credential = await this.webAuthnBrowser.getCredential(options);
      await firstValueFrom(this.webAuthnService.verifyTransfer(this.requestId, options.challengeId, credential));
      this.actionMessage.set('Confirmação concluída. A transferência está sendo processada.');
      this.loadRequest(false);
    } catch (error: unknown) {
      if (error instanceof DOMException && (error.name === 'NotAllowedError' || error.name === 'AbortError')) {
        this.errorMessage.set('A confirmação foi cancelada ou nenhuma chave de acesso ficou disponível. A solicitação continua em revisão.');
      } else if (error instanceof HttpErrorResponse && error.status === 409) {
        this.errorMessage.set('Esta confirmação expirou ou a solicitação mudou de estado. Atualize os dados e tente novamente.');
      } else {
        this.errorMessage.set(httpErrorMessage(error, 'Não foi possível confirmar a transferência. A solicitação permanece bloqueada.'));
      }
    } finally {
      this.isAuthorizing.set(false);
    }
  }

  private loadRequest(showLoading = true): void {
    this.errorMessage.set(null);
    if (!this.requestId) {
      this.errorMessage.set('Solicitação não encontrada.');
      this.isLoading.set(false);
      return;
    }
    if (showLoading) this.isLoading.set(true);
    this.transferService.findRequest(this.requestId).subscribe({
      next: (request) => {
        this.request.set(request);
        this.isLoading.set(false);
      },
      error: ({ error }) => {
        this.errorMessage.set(httpErrorMessage(error, 'Não foi possível carregar esta solicitação.'));
        this.isLoading.set(false);
      },
    });
  }

  private loadCredentials(): void {
    this.webAuthnService.findCredentials().subscribe({
      next: (credentials) => this.credentialsAvailable.set(credentials.length > 0),
      error: () => this.credentialsAvailable.set(false),
    });
  }
}
