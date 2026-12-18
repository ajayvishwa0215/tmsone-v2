export class ApiError extends Error {
  constructor(readonly status: number, message = `Request failed (${status})`,
    readonly problem?: Readonly<Record<string, unknown>>) {
    super(message)
  }

  get code(): string | undefined {
    return typeof this.problem?.code === 'string' ? this.problem.code : undefined
  }
}

export const sessionUnavailableEvent = 'tmsone:session-unavailable'

export async function csrfToken(signal?: AbortSignal | null): Promise<string> {
  const response = await fetch('/api/v1/auth/csrf', { signal })
  if (!response.ok) throw new Error('Could not establish a secure connection to the tmsOne.ai app.')
  const result: { token: string } = await response.json()
  return result.token
}

export async function api<T = unknown>(path: string, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers)
  if (init.body && !(init.body instanceof FormData)) headers.set('Content-Type', 'application/json')
  if (init.method && init.method !== 'GET') headers.set('X-XSRF-TOKEN', await csrfToken(init.signal))
  const response = await fetch(path, { ...init, headers, credentials: 'same-origin' })
  if (!response.ok) {
    if (response.status === 401 && (!path.startsWith('/api/v1/auth/') || path === '/api/v1/auth/me/password')) {
      window.dispatchEvent(new Event(sessionUnavailableEvent))
    }
    const problem = await response.json().catch(() => null) as Record<string, unknown> | null
    throw new ApiError(response.status, typeof problem?.detail === 'string' ? problem.detail : undefined, problem ?? undefined)
  }
  return (response.status === 204 ? null : await response.json()) as T
}
