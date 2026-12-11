import {Injectable} from '@angular/core';
import {
  HttpErrorResponse,
  HttpEvent,
  HttpHandler,
  HttpInterceptor,
  HttpRequest
} from '@angular/common/http';
import {Router} from '@angular/router';
import {catchError, Observable, throwError} from 'rxjs';
import {AuthService} from '../services/auth.service';
import {MemberSessionService} from '../services/member-session.service';
import {environment} from '../../environments/environment';

const WRITE_METHODS = ['POST', 'PUT', 'PATCH', 'DELETE'];
const ACTING_MEMBER_HEADER = 'X-Convoke-Member';

@Injectable()
export class AuthInterceptor implements HttpInterceptor {

  public constructor(
    private authService: AuthService,
    private router: Router,
    private memberSessionService: MemberSessionService
  ) {
  }

  public intercept(request: HttpRequest<unknown>, next: HttpHandler): Observable<HttpEvent<unknown>> {
    const isApiRequest = this.isApiRequest(request.url);
    const isLoginRequest = request.url.includes('/api/auth/login');
    const token = this.authService.getToken();

    const headers = this.buildHeaders(request, isApiRequest, isLoginRequest, token);
    const authRequest = Object.keys(headers).length > 0
      ? request.clone({setHeaders: headers})
      : request;

    return next.handle(authRequest).pipe(
      catchError((error: HttpErrorResponse) => {
        if (error.status === 401 && isApiRequest && !isLoginRequest) {
          this.authService.logout();
          this.router.navigate(['']);
        }

        return throwError(() => error);
      })
    );
  }

  private buildHeaders(request: HttpRequest<unknown>,
                       isApiRequest: boolean,
                       isLoginRequest: boolean,
                       token: string | null): Record<string, string> {
    const headers: Record<string, string> = {};

    if (isApiRequest && !isLoginRequest && token) {
      headers['Authorization'] = `Bearer ${token}`;
    }

    if (isApiRequest && this.isWriteMethod(request.method)) {
      const member = this.memberSessionService.currentMember();
      if (member !== null && member.groupId === this.authService.groupId()) {
        headers[ACTING_MEMBER_HEADER] = String(member.id);
      }
    }

    return headers;
  }

  private isWriteMethod(method: string): boolean {
    return WRITE_METHODS.includes(method.toUpperCase());
  }

  private isApiRequest(url: string): boolean {
    return url.startsWith(`${environment.baseUrl}/api/`)
      || url.startsWith('/api/')
      || url.startsWith('./api/')
      || url.startsWith('api/');
  }
}
