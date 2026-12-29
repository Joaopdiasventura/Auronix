import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { of, Subject, throwError } from 'rxjs';
import { vi } from 'vitest';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';
import { TransferReviewListPage } from './review-list-page';

describe('TransferReviewListPage', () => {
  let fixture: ComponentFixture<TransferReviewListPage>;
  let notificationEvents$: Subject<unknown>;

  const transferRequest = {
    id: 'review-request-id',
    status: 'UNDER_REVIEW' as const,
    amount: 12500,
    recipientName: 'Maria Example',
    recipientEmail: 'maria@example.test',
    createdAt: '2026-03-29T09:58:00.000Z',
    updatedAt: '2026-03-29T10:00:00.000Z',
  };
  const transferService = { findReviewRequests: vi.fn() };
  const notificationService = { connect: vi.fn() };

  async function createComponent(): Promise<void> {
    await TestBed.configureTestingModule({
      imports: [TransferReviewListPage],
      providers: [
        provideRouter([]),
        { provide: TransferService, useValue: transferService },
        { provide: NotificationService, useValue: notificationService },
      ],
    }).compileComponents();
    fixture = TestBed.createComponent(TransferReviewListPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
  }

  beforeEach(() => {
    TestBed.resetTestingModule();
    vi.clearAllMocks();
    notificationEvents$ = new Subject();
    notificationService.connect.mockReturnValue(notificationEvents$.asObservable());
    transferService.findReviewRequests.mockReturnValue(of({ content: [transferRequest], totalPages: 1 }));
  });

  it('shows the reviewed request details and action separately from the ledger history', async () => {
    await createComponent();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.textContent).toContain('Aguardando sua confirmação');
    expect(element.textContent).toContain('Maria Example');
    expect(element.textContent).toContain('maria@example.test');
    expect(element.textContent).toContain('Confirme esta transferência');
    expect(element.querySelector('a[href="/transfer/review/review-request-id"]')).not.toBeNull();
  });

  it('shows an empty state when no request is waiting for step-up', async () => {
    transferService.findReviewRequests.mockReturnValue(of({ content: [], totalPages: 0 }));
    await createComponent();

    expect((fixture.nativeElement as HTMLElement).textContent).toContain('Nenhuma confirmação pendente');
  });

  it('shows a recoverable error state', async () => {
    transferService.findReviewRequests.mockReturnValue(throwError(() => ({ error: {} })));
    await createComponent();

    const element = fixture.nativeElement as HTMLElement;
    expect(element.textContent).toContain('Não foi possível carregar as transferências em revisão.');
    expect(element.textContent).toContain('Tentar novamente');
  });

  it('reloads after a notification and requests the next page only when available', async () => {
    const laterPage$ = new Subject<{ content: typeof transferRequest[]; totalPages: number }>();
    transferService.findReviewRequests
      .mockReturnValueOnce(of({ content: [transferRequest], totalPages: 2 }))
      .mockReturnValueOnce(laterPage$.asObservable())
      .mockReturnValueOnce(of({ content: [transferRequest], totalPages: 2 }));
    await createComponent();

    const nextButton = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button'))
      .find((button) => button.textContent?.includes('Próxima'));
    nextButton?.click();
    fixture.detectChanges();
    expect(transferService.findReviewRequests).toHaveBeenCalledWith(1, 10);

    laterPage$.next({ content: [transferRequest], totalPages: 2 });
    laterPage$.complete();
    notificationEvents$.next({});
    await fixture.whenStable();
    fixture.detectChanges();
    expect(transferService.findReviewRequests).toHaveBeenCalledTimes(5);
  });
});
