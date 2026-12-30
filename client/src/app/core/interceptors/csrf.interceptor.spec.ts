import {
  HttpInterceptorFn,
  provideHttpClient,
  withFetch,
  withInterceptors,
} from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { HttpClient } from '@angular/common/http';
import { csrfInterceptor } from './csrf.interceptor';

describe('csrfInterceptor', () => {
  let http: HttpClient;
  let httpController: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(
          withFetch(),
          withInterceptors([
            csrfInterceptor,
            (request, next): ReturnType<HttpInterceptorFn> => next(request.clone({ withCredentials: true })),
          ]),
        ),
        provideHttpClientTesting(),
      ],
    });
    http = TestBed.inject(HttpClient);
    httpController = TestBed.inject(HttpTestingController);
  });

  afterEach(() => httpController.verify());

  it('bootstraps a token and sends it on an unsafe request with credentials', () => {
    http.post('/user/login', { email: 'user@example.com', password: 'Password1!' }).subscribe();

    const bootstrap = httpController.expectOne((request) => request.url.endsWith('/csrf'));
    expect(bootstrap.request.method).toBe('GET');
    expect(bootstrap.request.withCredentials).toBe(true);
    expect(bootstrap.request.headers.has('X-XSRF-TOKEN')).toBe(false);
    bootstrap.flush({ token: 'csrf-token-1' });

    const login = httpController.expectOne((request) => request.url.endsWith('/user/login'));
    expect(login.request.method).toBe('POST');
    expect(login.request.withCredentials).toBe(true);
    expect(login.request.headers.get('X-XSRF-TOKEN')).toBe('csrf-token-1');
    login.flush({ id: 'user-id' });
  });

  it('does not fetch a token for a safe read and fetches a fresh one after authentication changes', () => {
    http.post('/user/login', { email: 'user@example.com', password: 'Password1!' }).subscribe();
    const firstBootstrap = httpController.expectOne((request) => request.url.endsWith('/csrf'));
    firstBootstrap.flush({ token: 'csrf-token-1' });
    const login = httpController.expectOne((request) => request.url.endsWith('/user/login'));
    login.flush({ id: 'user-id' });

    http.get('/account').subscribe();
    const accountRead = httpController.expectOne((request) => request.url.endsWith('/account'));
    expect(accountRead.request.headers.has('X-XSRF-TOKEN')).toBe(false);
    accountRead.flush({ id: 'account-id' });

    http.patch('/user', { name: 'Joao' }).subscribe();
    const secondBootstrap = httpController.expectOne((request) => request.url.endsWith('/csrf'));
    secondBootstrap.flush({ token: 'csrf-token-2' });
    const update = httpController.expectOne((request) => request.url.endsWith('/user'));
    expect(update.request.headers.get('X-XSRF-TOKEN')).toBe('csrf-token-2');
    update.flush(null);
  });

  it('invalidates the cached token after a CSRF rejection', () => {
    http.patch('/user', { name: 'Joao' }).subscribe({ error: () => undefined });
    const bootstrap = httpController.expectOne((request) => request.url.endsWith('/csrf'));
    bootstrap.flush({ token: 'csrf-token-1' });
    const update = httpController.expectOne((request) => request.url.endsWith('/user'));
    update.flush({ message: 'Forbidden' }, { status: 403, statusText: 'Forbidden' });

    http.delete('/user').subscribe({ error: () => undefined });
    const freshBootstrap = httpController.expectOne((request) => request.url.endsWith('/csrf'));
    freshBootstrap.flush({ token: 'csrf-token-2' });
    const deletion = httpController.expectOne((request) => request.method === 'DELETE');
    expect(deletion.request.headers.get('X-XSRF-TOKEN')).toBe('csrf-token-2');
    deletion.flush(null);
  });

  it('invalidates the cached token after the authenticated session is refreshed', () => {
    http.patch('/user', { name: 'Joao' }).subscribe();
    const bootstrap = httpController.expectOne((request) => request.url.endsWith('/csrf'));
    bootstrap.flush({ token: 'csrf-token-1' });
    const update = httpController.expectOne((request) => request.method === 'PATCH');
    update.flush(null);

    http.get('/user').subscribe();
    const refresh = httpController.expectOne((request) => request.method === 'GET' && request.url.endsWith('/user'));
    refresh.flush({ id: 'user-id' });

    http.post('/payment-request', { amount: 100 }).subscribe();
    const freshBootstrap = httpController.expectOne((request) => request.url.endsWith('/csrf'));
    freshBootstrap.flush({ token: 'csrf-token-2' });
    const createCharge = httpController.expectOne((request) => request.url.endsWith('/payment-request'));
    expect(createCharge.request.headers.get('X-XSRF-TOKEN')).toBe('csrf-token-2');
    createCharge.flush({ id: 'request-id' });
  });
});
