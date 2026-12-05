import {computed, Injectable, signal} from '@angular/core';
import {HttpClient, HttpErrorResponse} from '@angular/common/http';
import {Observable, catchError, map, of, tap, throwError} from 'rxjs';
import {environment} from '../../environments/environment';
import {MemberSessionService} from './member-session.service';

export interface LoginResponse {
  token: string;
  groupId: number;
  groupName: string;
}

export class LoginThrottledError extends Error {
  public constructor(public readonly retryAfterSeconds: number | null) {
    super('Too many failed attempts');
    this.name = 'LoginThrottledError';
  }
}

export interface JwtClaims {
  sub?: string;
  groupId?: number;
  groupName?: string;
  iat?: number;
  exp?: number;
}

export const TOKEN_KEY = 'convoke.jwt';

function decodeToken(token: string | null): JwtClaims | null {
  if (!token) {
    return null;
  }

  try {
    const payload = token.split('.')[1];
    if (!payload) {
      return null;
    }

    const normalized = payload.replace(/-/g, '+').replace(/_/g, '/');
    const padded = normalized.padEnd(normalized.length + (4 - (normalized.length % 4)) % 4, '=');
    const decoded = decodeURIComponent(
      atob(padded)
        .split('')
        .map(char => '%' + ('00' + char.charCodeAt(0).toString(16)).slice(-2))
        .join('')
    );

    return JSON.parse(decoded) as JwtClaims;
  } catch {
    return null;
  }
}

function isExpired(claims: JwtClaims | null): boolean {
  return claims === null || typeof claims.exp !== 'number' || claims.exp * 1000 <= Date.now();
}

@Injectable({
  providedIn: 'root'
})
export class AuthService {

  private readonly tokenSignal = signal<string | null>(null);
  private sessionChecked = false;

  public readonly token = this.tokenSignal.asReadonly();

  public readonly claims = computed<JwtClaims | null>(() => decodeToken(this.tokenSignal()));

  public readonly isAuthenticated = computed<boolean>(() => {
    const claims = this.claims();
    return claims !== null && !isExpired(claims);
  });

  public readonly groupId = computed<number | null>(() => {
    const claims = this.claims();
    return claims && typeof claims.groupId === 'number' ? claims.groupId : null;
  });

  public constructor(
    private http: HttpClient,
    private memberSessionService: MemberSessionService
  ) {
    this.hydrateFromStorage();
  }

  public login(groupName: string, password: string): Observable<LoginResponse> {
    return this.http
      .post<LoginResponse>(`${environment.baseUrl}/api/auth/login`, {groupName, password})
      .pipe(
        tap((response: LoginResponse) => {
          this.storeToken(response.token);
        }),
        catchError((error: HttpErrorResponse) => {
          if (error.status === 429) {
            return throwError(() => new LoginThrottledError(this.retryAfterSeconds(error)));
          }
          return throwError(() => error);
        })
      );
  }

  public adoptSession(response: LoginResponse): void {
    this.storeToken(response.token);
  }

  public isSessionChecked(): boolean {
    return this.sessionChecked;
  }

  public validateSession(): Observable<boolean> {
    return this.http.get<void>(`${environment.baseUrl}/api/auth/session`).pipe(
      map(() => {
        this.sessionChecked = true;
        return true;
      }),
      catchError((error: HttpErrorResponse) => {
        if (error.status === 401) {
          this.logout();
          return of(false);
        }
        // A transient failure must not sign the user out; the next request retries.
        return of(true);
      })
    );
  }

  public logout(): void {
    localStorage.removeItem(TOKEN_KEY);
    this.tokenSignal.set(null);
    this.sessionChecked = false;
    this.memberSessionService.clearActiveMember();
  }

  public getToken(): string | null {
    return this.tokenSignal();
  }

  private retryAfterSeconds(error: HttpErrorResponse): number | null {
    const header = error.headers?.get('Retry-After');
    if (!header) {
      return null;
    }
    const seconds = Number(header);
    return Number.isFinite(seconds) && seconds > 0 ? Math.ceil(seconds) : null;
  }

  private storeToken(token: string): void {
    localStorage.setItem(TOKEN_KEY, token);
    this.tokenSignal.set(token);
    this.sessionChecked = true;
    this.clearMemberFromOtherGroup();
  }

  private clearMemberFromOtherGroup(): void {
    const member = this.memberSessionService.currentMember();
    if (member !== null && member.groupId !== this.groupId()) {
      this.memberSessionService.clearActiveMember();
    }
  }

  private hydrateFromStorage(): void {
    const stored = localStorage.getItem(TOKEN_KEY);

    if (!stored) {
      this.memberSessionService.clearActiveMember();
      return;
    }

    if (isExpired(decodeToken(stored))) {
      localStorage.removeItem(TOKEN_KEY);
      this.memberSessionService.clearActiveMember();
      return;
    }

    this.tokenSignal.set(stored);
  }
}
