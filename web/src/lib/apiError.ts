/**
 * Pulls a human-readable message out of an API error body — either a `{ error }` shape or an
 * ASP.NET (Validation)ProblemDetails. ValidationProblemDetails carries the real messages in
 * `errors` (keyed by field / Identity code); surface those over the generic title.
 */
export function apiErrorMessage(error: unknown, fallback: string): string {
  if (error && typeof error === 'object') {
    const e = error as {
      error?: string;
      detail?: string;
      title?: string;
      errors?: Record<string, string[]>;
    };
    if (e.errors && typeof e.errors === 'object') {
      const messages = Object.values(e.errors).flat().filter(Boolean);
      if (messages.length > 0) return messages.join(' ');
    }
    return e.error ?? e.detail ?? e.title ?? fallback;
  }
  return fallback;
}

/**
 * Like {@link apiErrorMessage}, but reads the HTTP status first.
 *
 * Some failures carry no body at all — the rate limiter returns 429 with zero bytes — so a
 * body-only reading falls through to the caller's fallback. On a sign-in form that means telling
 * someone their *correct* password is wrong while they're merely being throttled.
 */
export function apiErrorMessageFor(
  response: Response | undefined,
  error: unknown,
  fallback: string,
): string {
  const status = response?.status;
  if (status === 429) {
    const retryAfter = Number(response?.headers.get('Retry-After'));
    return Number.isFinite(retryAfter) && retryAfter > 0
      ? `Too many attempts. Try again in ${retryAfter} second${retryAfter === 1 ? '' : 's'}.`
      : 'Too many attempts. Try again in a minute.';
  }
  if (status !== undefined && status >= 500) {
    return 'The server is unavailable right now. Please try again in a moment.';
  }
  return apiErrorMessage(error, fallback);
}

/**
 * Why something typed isn't saved. `unreachable` may pass by itself and is tried again; `refused`
 * stays refused until the text changes; `gone` means there is nothing left to save it to.
 */
export class SaveError extends Error {
  readonly kind: 'unreachable' | 'refused' | 'gone';

  constructor(message: string, kind: SaveError['kind']) {
    super(message);
    this.kind = kind;
  }
}

/** The {@link SaveError} for an API answer that isn't a success. */
export function saveErrorFor(response: Response, error: unknown): SaveError {
  const { status } = response;
  if (status === 401 || status === 408 || status === 429 || status >= 500)
    return new SaveError(apiErrorMessageFor(response, null, 'The server can’t be reached.'), 'unreachable');
  if (status === 403 || status === 404)
    return new SaveError('The note was deleted, or you can no longer edit it.', 'gone');
  return new SaveError(apiErrorMessage(error, 'The server refused it.'), 'refused');
}

/** Any failure as a {@link SaveError}: what isn't one yet is a request that never got an answer. */
export function asSaveError(e: unknown): SaveError {
  return e instanceof SaveError ? e : new SaveError('The server can’t be reached.', 'unreachable');
}
