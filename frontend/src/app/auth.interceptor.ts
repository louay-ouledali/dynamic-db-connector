// src/app/auth.interceptor.ts
import { Injectable } from '@angular/core';
import {
  HttpRequest,
  HttpHandler,
  HttpEvent,
  HttpInterceptor,
  HTTP_INTERCEPTORS // This is important for providing the interceptor
} from '@angular/common/http';
import { Observable, throwError } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { AuthService } from './services/auth.service'; // Import your AuthService
import { Router } from '@angular/router';

@Injectable()
export class AuthInterceptor implements HttpInterceptor {

  constructor(private authService: AuthService, private router: Router) {}

  /**
   * Intercepts outgoing HTTP requests to add the JWT token if available.
   * @param request The outgoing HttpRequest.
   * @param next The next HttpHandler in the chain.
   * @returns An Observable of the HttpEvent.
   */
  intercept(request: HttpRequest<unknown>, next: HttpHandler): Observable<HttpEvent<unknown>> {
    let authReq = request;
    const token = this.authService.getToken(); // Get the token from AuthService

    const isAuthEndpoint = request.url.includes('/api/auth/login');
    // If a token exists and it's not the login call, add the Authorization header
    if (token != null && !isAuthEndpoint) {
      authReq = request.clone({
        headers: request.headers.set('Authorization', 'Bearer ' + token)
      });
    }
    return next.handle(authReq).pipe(
      catchError(err => {
        // Only logout on 401 (unauthorized) or JWT-related 403s
        // Don't logout on application-level 403s (like READ_ONLY_ENFORCED)
        if (err.status === 401) {
          this.authService.clearLocalStorage();
          this.router.navigate(['/login']);
        } else if (err.status === 403) {
          // Check if this is a JWT/auth-related 403 vs application authorization
          const errorBody = err.error;
          const isAuthRelated = errorBody && (
            typeof errorBody === 'string' && errorBody.toLowerCase().includes('access denied') ||
            errorBody.error && errorBody.error.toLowerCase().includes('access denied') ||
            errorBody.message && errorBody.message.toLowerCase().includes('access denied')
          );
          // Only logout for auth-related 403s, not for business logic denials
          if (isAuthRelated && !errorBody.code) {
            this.authService.clearLocalStorage();
            this.router.navigate(['/login']);
          }
        }
        return throwError(() => err);
      })
    ); // Continue with the modified or original request
  }
}

// This array is used to provide the interceptor in app.module.ts
export const authInterceptorProviders = [
  { provide: HTTP_INTERCEPTORS, useClass: AuthInterceptor, multi: true }
];
