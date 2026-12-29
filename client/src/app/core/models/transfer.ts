import { AccountSummary } from './account';

export interface Transfer {
  id: string;
  payer: AccountSummary;
  payee: AccountSummary;
  amount: number;
  payerBalanceBefore: number;
  payerBalanceAfter: number;
  payeeBalanceBefore: number;
  payeeBalanceAfter: number;
  createdAt: string;
}

export type TransferRequestStatus =
  | 'PENDING_EVALUATION'
  | 'UNDER_REVIEW'
  | 'AUTHORIZED_FOR_SETTLEMENT'
  | 'REJECTED'
  | 'COMPLETED'
  | 'TECHNICAL_FAILURE';

export interface TransferRequest {
  id: string;
  status: TransferRequestStatus;
  amount: number;
  recipientName: string;
  recipientEmail: string;
  createdAt: string;
  updatedAt: string;
}
