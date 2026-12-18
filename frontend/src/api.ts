export interface ApiResponse<T> {
  success: boolean
  message: string
  data: T
}

export interface AccountProfile {
  accountId: number
  emailVerified: boolean
  email: string
  role: 'CUSTOMER' | 'BRANCH_ADMIN' | 'SUPER_ADMIN'
  fullName: string | null
  phone: string | null
}

export interface LoginResult {
  authenticated: boolean
  twoFactorRequired: boolean
  account: AccountProfile | null
}

export interface ActiveSession {
  sessionId: number
  loginAt: string
  lastActivityAt: string | null
  expiresAt: string
  device: string
  browser: string
  approximateLocation: string
  current: boolean
}

export interface BranchInfo {
  branchId: number
  name: string
  address: string
  status: string
}

export interface Movie {
  movieId: number
  title: string
  description: string
  durationMin: number
  language: string | null
  genre: string | null
  trailerUrl: string | null
  status: 'ACTIVE' | 'INACTIVE'
  releaseDate: string | null
  ageRating: string | null
  bookings: number
  recentBookings: number
  posterAvailable: boolean
}

export class ApiError extends Error {
  readonly status: number

  constructor(message: string, status: number) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

export async function apiRequest<T>(
  path: string,
  options: { method?: string; body?: unknown; requestKey?: string } = {},
): Promise<T> {
  const method = options.method ?? 'GET'
  const headers = new Headers()
  if (options.requestKey) headers.set('Idempotency-Key', options.requestKey)
  let body: BodyInit | undefined

  if (options.body !== undefined) {
    if (options.body instanceof FormData) {
      body = options.body
    } else {
      headers.set('Content-Type', 'application/json')
      body = JSON.stringify(options.body)
    }
  }

  if (!['GET', 'HEAD', 'OPTIONS'].includes(method.toUpperCase())) {
    const csrfResponse = await fetch('/api/v1/auth/csrf', {
      credentials: 'include',
    })
    const csrfPayload = (await csrfResponse.json()) as ApiResponse<string>
    if (!csrfResponse.ok || !csrfPayload.success) {
      throw new ApiError(csrfPayload.message || 'Could not prepare a secure request', csrfResponse.status)
    }
    headers.set('X-CSRF-TOKEN', csrfPayload.data)
  }

  const response = await fetch(path, {
    method,
    headers,
    body,
    credentials: 'include',
  })
  if (!response.headers.get('content-type')?.includes('json')) {
    throw new ApiError('The booking service is unavailable. Please try again later.', response.status)
  }
  const payload = (await response.json()) as ApiResponse<T> & {
    errors?: string[]
  }

  if (!response.ok || !payload.success) {
    const details = payload.errors?.filter(Boolean).join(' ')
    throw new ApiError(
      details ? `${payload.message}: ${details}` : payload.message || 'Request failed',
      response.status,
    )
  }
  return payload.data
}
