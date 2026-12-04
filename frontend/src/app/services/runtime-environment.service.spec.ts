import {isDevelopmentServerPort} from './runtime-environment.service';

describe('RuntimeEnvironmentService', () => {
  it('treats only port 4200 as the development server', () => {
    expect(isDevelopmentServerPort('4200')).toBeTrue();
    expect(isDevelopmentServerPort('8080')).toBeFalse();
    expect(isDevelopmentServerPort('')).toBeFalse();
    expect(isDevelopmentServerPort('42000')).toBeFalse();
  });
});
