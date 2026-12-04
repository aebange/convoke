import {Injectable} from '@angular/core';

export const DEVELOPMENT_SERVER_PORT = '4200';

export function isDevelopmentServerPort(port: string): boolean {
  return port === DEVELOPMENT_SERVER_PORT;
}

@Injectable({
  providedIn: 'root'
})
export class RuntimeEnvironmentService {

  public isDevelopmentServer(): boolean {
    return isDevelopmentServerPort(window.location.port);
  }
}
