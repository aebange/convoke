import {AbstractControl, AsyncValidatorFn, ValidationErrors, ValidatorFn} from '@angular/forms';
import {HttpClient} from '@angular/common/http';
import {catchError, map, Observable, of, switchMap, timer} from 'rxjs';
import {environment} from '../../environments/environment';

const GROUP_NAME_PATTERN = /^[a-zA-Z0-9_-]+$/;
const NAME_CHECK_DEBOUNCE_MS = 400;

interface GroupNameAvailability {
  name: string;
  exists: boolean;
  available: boolean;
  message: string;
}

export function passwordMinLength(min: number): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const value = typeof control.value === 'string' ? control.value : '';
    if (value.length === 0) {
      return null;
    }
    return value.length >= min
      ? null
      : {passwordMinLength: {requiredLength: min, actualLength: value.length}};
  };
}

export function passwordContainsLetter(): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const value = typeof control.value === 'string' ? control.value : '';
    if (value.length === 0) {
      return null;
    }
    return /[A-Za-z]/.test(value) ? null : {passwordLetter: true};
  };
}

export function passwordContainsNumber(): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const value = typeof control.value === 'string' ? control.value : '';
    if (value.length === 0) {
      return null;
    }
    return /\d/.test(value) ? null : {passwordNumber: true};
  };
}

/**
 * Limits a string to a maximum number of UTF-8 bytes (BCrypt caps secrets at 72 bytes).
 */
export function maxBytes(max: number): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const value = typeof control.value === 'string' ? control.value : '';
    if (value.length === 0) {
      return null;
    }
    const bytes = new TextEncoder().encode(value).length;
    return bytes <= max ? null : {maxBytes: {max, actualBytes: bytes}};
  };
}

/**
 * Rejects values that are empty or only whitespace. Empty values are left to
 * `Validators.required` so the error message stays accurate.
 */
export function nonBlank(): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const value = typeof control.value === 'string' ? control.value : '';
    if (value.length === 0) {
      return null;
    }
    return value.trim().length > 0 ? null : {blank: true};
  };
}

/**
 * Group-level validator: the admin passphrase must not equal the group password.
 */
export function passphraseDiffersFrom(passwordControlName = 'groupPassword'): ValidatorFn {
  return (group: AbstractControl): ValidationErrors | null => {
    const password = group.get(passwordControlName)?.value;
    const passphrase = group.get('adminPassphrase')?.value;

    if (typeof password !== 'string' || typeof passphrase !== 'string') {
      return null;
    }
    if (password.length === 0 || passphrase.length === 0) {
      return null;
    }

    return password === passphrase ? {passphraseMatchesPassword: true} : null;
  };
}

/**
 * Group-level validator: a confirmation field must equal its original field. Empty confirmations
 * are left to `Validators.required`.
 */
export function confirmationMatches(
  originalControlName: string,
  confirmationControlName: string,
  errorKey: string
): ValidatorFn {
  return (group: AbstractControl): ValidationErrors | null => {
    const original = group.get(originalControlName)?.value;
    const confirmation = group.get(confirmationControlName)?.value;

    if (typeof original !== 'string' || typeof confirmation !== 'string') {
      return null;
    }
    if (confirmation.length === 0) {
      return null;
    }

    return original === confirmation ? null : {[errorKey]: true};
  };
}

/**
 * Verifies that the entered group name is still available (not taken) when creating a group.
 * The check-name endpoint treats the lookup case-insensitively.
 */
export function groupNameAvailable(http: HttpClient): AsyncValidatorFn {
  return (control: AbstractControl): Observable<ValidationErrors | null> => {
    const raw = typeof control.value === 'string' ? control.value.trim() : '';

    if (!raw || !GROUP_NAME_PATTERN.test(raw)) {
      return of(null);
    }

    return timer(NAME_CHECK_DEBOUNCE_MS).pipe(
      switchMap(() => http.get<GroupNameAvailability>(
        `${environment.baseUrl}/api/groups/check-name`,
        {params: {name: raw}}
      )),
      map((response: GroupNameAvailability) => response.exists ? {groupNameTaken: true} : null),
      catchError(() => of({checkFailed: true}))
    );
  };
}

/**
 * Verifies that the entered group name exists (case-insensitively) before the password field
 * is unlocked. The endpoint treats the lookup case-insensitively.
 */
export function groupExistsValidator(http: HttpClient): AsyncValidatorFn {
  return (control: AbstractControl): Observable<ValidationErrors | null> => {
    const raw = typeof control.value === 'string' ? control.value.trim() : '';

    // Empty or malformed names are reported by the synchronous validators.
    if (!raw || !GROUP_NAME_PATTERN.test(raw)) {
      return of(null);
    }

    return timer(NAME_CHECK_DEBOUNCE_MS).pipe(
      switchMap(() => http.get<GroupNameAvailability>(
        `${environment.baseUrl}/api/groups/check-name`,
        {params: {name: raw}}
      )),
      map((response: GroupNameAvailability) => response.exists ? null : {groupNotFound: true}),
      catchError(() => of({checkFailed: true}))
    );
  };
}
