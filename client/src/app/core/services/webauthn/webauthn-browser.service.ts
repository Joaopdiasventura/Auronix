import { Injectable } from '@angular/core';
import { WebAuthnChallengeOptions } from './webauthn.service';
import { createWebAuthnCredential, getWebAuthnCredential, supportsWebAuthn } from './webauthn-browser';

@Injectable({ providedIn: 'root' })
export class WebAuthnBrowserService {
  public supportsWebAuthn(): boolean {
    return supportsWebAuthn();
  }

  public createCredential(options: WebAuthnChallengeOptions): Promise<Record<string, unknown>> {
    return createWebAuthnCredential(options);
  }

  public getCredential(options: WebAuthnChallengeOptions): Promise<Record<string, unknown>> {
    return getWebAuthnCredential(options);
  }
}
