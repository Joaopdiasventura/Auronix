import { provideHttpClient, withFetch } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { WebAuthnRequiresHttpsError, WebAuthnService } from './webauthn.service';

describe('WebAuthnService', () => {
  let service: WebAuthnService;
  let httpController: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(withFetch()), provideHttpClientTesting()],
    });
    service = TestBed.inject(WebAuthnService);
    httpController = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpController.verify());

  it('does not send a registration password to a non-HTTPS API URL', async () => {
    await expect(firstValueFrom(service.registrationOptions('Password1!')))
      .rejects.toBeInstanceOf(WebAuthnRequiresHttpsError);

    httpController.expectNone((request) => request.url.endsWith('/webauthn/registration/options'));
  });
});
