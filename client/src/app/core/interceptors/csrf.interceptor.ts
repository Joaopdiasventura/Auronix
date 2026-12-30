import { HttpErrorResponse, HttpEvent, HttpInterceptorFn, HttpResponse } from '@angular/common/http';
import { inject } from '@angular/core';
import { catchError, switchMap, tap, throwError } from 'rxjs';
import { CsrfTokenService } from '../services/csrf/csrf-token.service';

const SAFE_METHODS = new Set(['GET', 'HEAD', 'OPTIONS']);
const AUTHENTICATION_PATHS = new Set(['/user', '/user/login', '/user/logout']);

function requestPath(url: string): string {
  try {
    return new URL(url, globalThis.location?.origin ?? 'http://localhost').pathname.replace(/\/$/, '') || '/';
  } catch {
    return url;
  }
}

export const csrfInterceptor: HttpInterceptorFn = (request, next) => {
  const tokenService = inject(CsrfTokenService);
  const path = requestPath(request.url);
  const isAuthChange = [...AUTHENTICATION_PATHS].some((authPath) => path === authPath || path.endsWith(authPath))
    && (request.method === 'GET' || request.method === 'POST');

  const requestEvents = SAFE_METHODS.has(request.method)
    ? next(request)
    : tokenService.getToken().pipe(
        switchMap((token) => next(request.clone({ setHeaders: { 'X-XSRF-TOKEN': token } }))),
      );

  return requestEvents.pipe(
    tap((event: HttpEvent<unknown>) => {
      if (event instanceof HttpResponse && isAuthChange) tokenService.invalidate();
    }),
    catchError((error: unknown) => {
      if (error instanceof HttpErrorResponse && (error.status === 401 || error.status === 403)) {
        tokenService.invalidate();
      }
      return throwError(() => error);
    }),
  );
};
