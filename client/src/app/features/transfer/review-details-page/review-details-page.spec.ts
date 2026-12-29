import { ComponentFixture, TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of, Subject } from 'rxjs';
import { vi } from 'vitest';
import { NotificationEventType } from '../../../core/enums/notification/notification-event-type.enum';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';
import { WebAuthnBrowserService } from '../../../core/services/webauthn/webauthn-browser.service';
import { WebAuthnService } from '../../../core/services/webauthn/webauthn.service';
import { TransferReviewDetailsPage } from './review-details-page';

describe('TransferReviewDetailsPage', () => {
  let fixture: ComponentFixture<TransferReviewDetailsPage>;
  let notificationEvents$: Subject<unknown>;

  const reviewRequest = {
    id: 'review-request-id',
    status: 'UNDER_REVIEW' as const,
    amount: 12500,
    recipientName: 'Maria Example',
    recipientEmail: 'maria@example.test',
    createdAt: '2026-03-29T09:58:00.000Z',
    updatedAt: '2026-03-29T10:00:00.000Z',
  };
  const transferService = { findRequest: vi.fn(), findReviewRequests: vi.fn() };
  const webAuthnService = { findCredentials: vi.fn(), authenticationOptions: vi.fn(), verifyTransfer: vi.fn() };
  const browserService = { supportsWebAuthn: vi.fn(), getCredential: vi.fn() };
  const notificationService = { connect: vi.fn() };

  async function createComponent(): Promise<void> {
    await TestBed.configureTestingModule({
      imports: [TransferReviewDetailsPage],
      providers: [
        provideRouter([]),
        {
          provide: ActivatedRoute,
          useValue: { snapshot: { paramMap: convertToParamMap({ requestId: reviewRequest.id }) } },
        },
        { provide: TransferService, useValue: transferService },
        { provide: WebAuthnService, useValue: webAuthnService },
        { provide: WebAuthnBrowserService, useValue: browserService },
        { provide: NotificationService, useValue: notificationService },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(TransferReviewDetailsPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  beforeEach(() => {
    TestBed.resetTestingModule();
    vi.clearAllMocks();
    notificationEvents$ = new Subject();
    notificationService.connect.mockReturnValue(notificationEvents$.asObservable());
    transferService.findRequest.mockReturnValue(of(reviewRequest));
    transferService.findReviewRequests.mockReturnValue(of({ content: [], totalElements: 0 }));
    webAuthnService.findCredentials.mockReturnValue(of([{ id: 'credential-id', createdAt: reviewRequest.createdAt, lastUsedAt: null }]));
    browserService.supportsWebAuthn.mockReturnValue(true);
  });

  it('shows the amount, recipient, and customer confirmation guidance', async () => {
    await createComponent();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.textContent).toContain('R$');
    expect(element.textContent).toContain('Maria Example');
    expect(element.textContent).not.toContain(reviewRequest.id);
    expect(element.textContent).toContain('Confirme se você iniciou esta transferência');
    expect(element.textContent).toContain('Confira o valor e o destinatário.');
    expect(element.textContent).not.toContain('sinal de risco');
    expect(element.textContent).not.toContain('fraudScore');
    expect(element.textContent).not.toContain('REVIEW_THRESHOLD_EXCEEDED');
  });

  it('starts request-bound WebAuthn only after the user activates the button', async () => {
    webAuthnService.authenticationOptions.mockReturnValue(of({ challengeId: 'challenge-id', options: { publicKey: {} } }));
    browserService.getCredential.mockResolvedValue({ id: 'credential-id' });
    webAuthnService.verifyTransfer.mockReturnValue(of({ status: 'AUTHORIZED_FOR_SETTLEMENT', requestId: reviewRequest.id }));
    await createComponent();

    expect(webAuthnService.authenticationOptions).not.toHaveBeenCalled();
    const button = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'))
      .find((item) => item.textContent?.includes('Confirmar com chave de acesso'));
    button?.click();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(webAuthnService.authenticationOptions).toHaveBeenCalledWith(reviewRequest.id);
    expect(webAuthnService.verifyTransfer).toHaveBeenCalledWith(reviewRequest.id, 'challenge-id', { id: 'credential-id' });
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Recebemos sua confirmação');
  });

  it('shows unsupported-browser help and refreshes on a matching status event', async () => {
    browserService.supportsWebAuthn.mockReturnValue(false);
    transferService.findRequest.mockReturnValueOnce(of(reviewRequest)).mockReturnValueOnce(of({
      ...reviewRequest,
      status: 'AUTHORIZED_FOR_SETTLEMENT' as const,
    }));
    await createComponent();

    const button = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'))
      .find((item) => item.textContent?.includes('Confirmar com chave de acesso'));
    button?.click();
    await fixture.whenStable();
    fixture.detectChanges();
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('não consegue abrir a confirmação de segurança');
    expect(webAuthnService.authenticationOptions).not.toHaveBeenCalled();

    notificationEvents$.next({
      id: 'notification-id',
      type: NotificationEventType.TransferRequestUpdated,
      data: { requestId: reviewRequest.id, status: 'AUTHORIZED_FOR_SETTLEMENT', updatedAt: reviewRequest.updatedAt },
    });
    await fixture.whenStable();
    fixture.detectChanges();
    expect(transferService.findRequest).toHaveBeenCalledTimes(2);
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Confirmação recebida');
  });

  it('keeps a canceled browser ceremony in review', async () => {
    webAuthnService.authenticationOptions.mockReturnValue(of({ challengeId: 'challenge-id', options: { publicKey: {} } }));
    browserService.getCredential.mockRejectedValue(new DOMException('cancelled', 'NotAllowedError'));
    await createComponent();

    const button = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'))
      .find((item) => item.textContent?.includes('Confirmar com chave de acesso'));
    button?.click();
    await fixture.whenStable();
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).textContent).toContain('A confirmação foi cancelada');
    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Confirme esta transferência');
    expect(webAuthnService.verifyTransfer).not.toHaveBeenCalled();
  });
});
