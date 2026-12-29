import { NotificationEventType } from '../enums/notification/notification-event-type.enum';

export interface TransferCompletedNotificationData {
  transactionId: string;
  amount: number;
  payerAccountId: string;
  payeeAccountId: string;
  createdAt: string;
  type: string;
}

export interface TransferRequestUpdatedNotificationData {
  requestId: string;
  status: 'PENDING_EVALUATION' | 'UNDER_REVIEW' | 'AUTHORIZED_FOR_SETTLEMENT' | 'REJECTED' | 'COMPLETED' | 'TECHNICAL_FAILURE';
  updatedAt: string;
  type: string;
}

export interface NotificationEventDataMap {
  [NotificationEventType.TransferCompleted]: TransferCompletedNotificationData;
  [NotificationEventType.TransferRequestUpdated]: TransferRequestUpdatedNotificationData;
}

export type NotificationStreamEvent<T extends NotificationEventType = NotificationEventType> =
  T extends NotificationEventType
    ? {
        id: string;
        type: T;
        data: NotificationEventDataMap[T];
      }
    : never;
