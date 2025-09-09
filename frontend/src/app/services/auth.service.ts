// src/app/services/auth.service.ts
import { Injectable } from '@angular/core';
import { HttpClient, HttpHeaders } from '@angular/common/http';
import { BehaviorSubject, Observable, of } from 'rxjs';
import { catchError, map, tap } from 'rxjs/operators';

const AUTH_API = '/api/auth/';

interface JwtResponse {
  token: string;
  type?: string;
  username: string;
  roles: string[];
}

@Injectable({
  providedIn: 'root'
})
export class AuthService {
  private tokenKey = 'jwtToken';
  private userKey = 'currentUser';
  private userSubject = new BehaviorSubject<JwtResponse | null>(null);

  constructor(private http: HttpClient) {
    // Initialize from localStorage on startup
    const existing = this.getUser();
    if (existing) this.userSubject.next(existing);
  }

  user$ = this.userSubject.asObservable();

  login(username: string, password: string): Observable<JwtResponse> {
    return this.http.post<JwtResponse>(AUTH_API + 'login', { username, password }, {
      headers: new HttpHeaders({ 'Content-Type': 'application/json' })
    }).pipe(
      map(response => {
        if (response && response.token) {
          this.saveToken(response.token);
          this.saveUser(response);
        }
        return response;
      })
    );
  }

  /**
   * UPDATED: Logs out the user by first notifying the backend,
   * then clearing local storage on success.
   */
  logout(): Observable<any> {
    return this.http.post(AUTH_API + 'logout', {}, { responseType: 'text' })
      .pipe(
        tap(() => this.clearLocalStorage()),
        // Ensure we clear locally even if server returns 401/500
        catchError(() => {
          this.clearLocalStorage();
          return of('logged out');
        })
      );
  }
  
  /**
   * NEW: Public method to clear local storage, can be used as a fallback.
   */
  public clearLocalStorage(): void {
    localStorage.removeItem(this.tokenKey);
    localStorage.removeItem(this.userKey);
  this.userSubject.next(null);
  }

  public saveToken(token: string): void {
    localStorage.setItem(this.tokenKey, token);
  }

  public getToken(): string | null {
    return localStorage.getItem(this.tokenKey);
  }

  public isLoggedIn(): boolean {
  const token = this.getToken();
  return !!token && !this.isTokenExpired(token);
  }

  public saveUser(user: JwtResponse): void {
    localStorage.setItem(this.userKey, JSON.stringify(user));
  this.userSubject.next(user);
  }

  public getUser(): JwtResponse | null {
    const user = localStorage.getItem(this.userKey);
    return user ? JSON.parse(user) : null;
  }

  public getUserRoles(): string[] {
    const user = this.getUser();
    return user && user.roles ? user.roles : [];
  }

  public isAdmin(): boolean {
    const roles = this.getUserRoles();
    return roles.includes('ROLE_ADMIN');
  }

  public getUsername(): string | null {
    return this.getUser()?.username ?? null;
  }

  // --- JWT helpers ---
  private decodePayload(token: string): any | null {
    try {
      const payload = token.split('.')[1];
      const decoded = atob(payload.replace(/-/g, '+').replace(/_/g, '/'));
      return JSON.parse(decoded);
    } catch {
      return null;
    }
  }

  public isTokenExpired(token?: string): boolean {
    const t = token || this.getToken();
    if (!t) return true;
    const payload = this.decodePayload(t);
    if (!payload || !payload.exp) return true;
    const nowSec = Math.floor(Date.now() / 1000);
    return payload.exp < nowSec;
  }
}
