import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable, finalize, map, of, shareReplay, tap } from 'rxjs';

interface CsrfTokenResponse {
  token: string;
}

declare const API_URL: string;

@Injectable({ providedIn: 'root' })
export class CsrfTokenService {
  private readonly http = inject(HttpClient);
  private currentToken: string | null = null;
  private pendingToken: Observable<string> | null = null;
  private generation = 0;

  public getToken(): Observable<string> {
    if (this.currentToken) return of(this.currentToken);
    if (this.pendingToken) return this.pendingToken;

    const generation = this.generation;
    this.pendingToken = this.http.get<CsrfTokenResponse>(`${API_URL}/csrf`).pipe(
      map(({ token }) => {
        if (!token) throw new Error('The server returned an empty CSRF token.');
        return token;
      }),
      tap((token) => {
        if (generation === this.generation) this.currentToken = token;
      }),
      finalize(() => {
        if (generation === this.generation) this.pendingToken = null;
      }),
      shareReplay({ bufferSize: 1, refCount: false }),
    );

    return this.pendingToken;
  }

  public invalidate(): void {
    this.generation += 1;
    this.currentToken = null;
    this.pendingToken = null;
  }
}
