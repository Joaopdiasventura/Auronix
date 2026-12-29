import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { Observable, of, Subject } from 'rxjs';
import { vi } from 'vitest';
import { NotificationEventType } from '../../../core/enums/notification/notification-event-type.enum';
import { NotificationStreamEvent } from '../../../core/models/notification';
import { NotificationService } from '../../../core/services/notification/notification.service';
import { TransferService } from '../../../core/services/transfer/transfer.service';
import { TransferRequestPage } from './request-page';

describe('TransferRequestPage', () => {
  it('shows public review status and refreshes after an SSE update without showing fraud internals', async () => {
    const requestId = 'request-123';
    const events$ = new Subject<NotificationStreamEvent>();
    const findRequest = vi.fn()
      .mockReturnValueOnce(of({
        id: requestId,
        status: 'UNDER_REVIEW',
        amount: 3500,
        createdAt: '2026-03-29T10:00:00.000Z',
        updatedAt: '2026-03-29T10:01:00.000Z',
      }))
      .mockReturnValueOnce(of({
        id: requestId,
        status: 'COMPLETED',
        amount: 3500,
        createdAt: '2026-03-29T10:00:00.000Z',
        updatedAt: '2026-03-29T10:02:00.000Z',
      }));

    await TestBed.configureTestingModule({
      imports: [TransferRequestPage],
      providers: [
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: convertToParamMap({ id: requestId }) } } },
        { provide: NotificationService, useValue: { connect: (): Observable<NotificationStreamEvent> => events$.asObservable() } },
        { provide: TransferService, useValue: { findRequest } },
      ],
    }).compileComponents();

    const fixture = TestBed.createComponent(TransferRequestPage);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    const element = fixture.nativeElement as HTMLElement;
    expect(element.textContent).toContain('Confirme esta transferência');
    expect(element.textContent).toContain('Confira o valor e o destinatário.');
    expect(element.textContent).not.toContain(requestId);
    expect(element.textContent).not.toContain('score');

    events$.next({
      id: 'notification-id',
      type: NotificationEventType.TransferRequestUpdated,
      data: {
        requestId,
        status: 'COMPLETED',
        updatedAt: '2026-03-29T10:02:00.000Z',
        type: NotificationEventType.TransferRequestUpdated,
      },
    });
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();

    expect(element.textContent).toContain('Transferência concluída');
    expect(findRequest).toHaveBeenCalledTimes(2);
  });
});
