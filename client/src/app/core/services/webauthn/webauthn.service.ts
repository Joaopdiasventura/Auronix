import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable, throwError } from 'rxjs';

export interface WebAuthnChallengeOptions {
  challengeId: string;
  options: {
    publicKey: Record<string, unknown>;
  };
}

export interface WebAuthnCredentialSummary {
  id: string;
  createdAt: string;
  lastUsedAt: string | null;
}

export class WebAuthnRequiresHttpsError extends Error {
  public constructor() {
    super('O cadastro de chave de acesso exige uma conexão HTTPS.');
    this.name = 'WebAuthnRequiresHttpsError';
  }
}

declare const API_URL: string;

@Injectable({ providedIn: 'root' })
export class WebAuthnService {
  private readonly apiUrl = `${API_URL}/webauthn`;
  private readonly http = inject(HttpClient);

  public findCredentials(): Observable<WebAuthnCredentialSummary[]> {
    return this.http.get<WebAuthnCredentialSummary[]>(`${this.apiUrl}/credentials`);
  }

  public registrationOptions(currentPassword: string): Observable<WebAuthnChallengeOptions> {
    if (new URL(API_URL, globalThis.location.origin).protocol !== 'https:') {
      return throwError(() => new WebAuthnRequiresHttpsError());
    }
    return this.http.post<WebAuthnChallengeOptions>(`${this.apiUrl}/registration/options`, { password: currentPassword });
  }

  public verifyRegistration(challengeId: string, credential: Record<string, unknown>): Observable<void> {
    return this.http.post<void>(`${this.apiUrl}/registration/verify`, { challengeId, credential });
  }

  public revokeCredential(credentialId: string): Observable<void> {
    return this.http.delete<void>(`${this.apiUrl}/credentials/${credentialId}`);
  }

  public authenticationOptions(requestId: string): Observable<WebAuthnChallengeOptions> {
    return this.http.post<WebAuthnChallengeOptions>(
      `${API_URL}/transaction/request/${requestId}/webauthn/options`,
      {},
    );
  }

  public verifyTransfer(
    requestId: string,
    challengeId: string,
    credential: Record<string, unknown>,
  ): Observable<{ status: string; requestId: string }> {
    return this.http.post<{ status: string; requestId: string }>(
      `${API_URL}/transaction/request/${requestId}/webauthn/verify`,
      { challengeId, credential },
    );
  }
}
