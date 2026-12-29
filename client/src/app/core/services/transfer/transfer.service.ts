import { HttpClient, HttpParams } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { CreateTransferDto } from '../../../shared/dto/transfer/create-transfer.dto.ts';
import { Observable } from 'rxjs';
import { Transfer, TransferRequest } from '../../models/transfer';
import { PageDto } from '../../../shared/dto/page.dto';

declare const API_URL: string;

@Injectable({
  providedIn: 'root',
})
export class TransferService {
  private readonly apiUrl = API_URL + '/transaction';
  private readonly http = inject(HttpClient);

  public create(createTransferDto: CreateTransferDto): Observable<TransferRequest> {
    return this.http.post<TransferRequest>(this.apiUrl, createTransferDto);
  }

  public findRequest(id: string): Observable<TransferRequest> {
    return this.http.get<TransferRequest>(`${this.apiUrl}/request/${id}`);
  }

  public findById(id: string): Observable<Transfer> {
    return this.http.get<Transfer>(this.apiUrl + '/' + id);
  }

  public findMany(page: number, size: number): Observable<PageDto<Transfer>> {
    const params = new HttpParams()
      .set('page', String(page))
      .set('size', String(size))
      .set('sort', 'createdAt,desc');

    return this.http.get<PageDto<Transfer>>(this.apiUrl, {
      params,
    });
  }

  public findReviewRequests(page: number, size: number): Observable<PageDto<TransferRequest>> {
    const params = new HttpParams()
      .set('status', 'UNDER_REVIEW')
      .set('page', String(page))
      .set('size', String(size))
      .set('sort', 'createdAt,desc');

    return this.http.get<PageDto<TransferRequest>>(`${this.apiUrl}/requests`, { params });
  }
}
