// The dashboard only calls relative /api/... URLs: Nginx (container) or the Vite dev proxy forwards them to the gateway.

export class ApiError extends Error {
  readonly status: number

  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

export interface RequestOptions {
  params?: Record<string, string>
  signal: AbortSignal
  timeoutMs: number
}

// `npm run dev:mock` serves mock/*.json instead of the gateway. MODE is replaced at build time,
// so the production bundle contains neither the mock code nor the mock data.
const isMock = import.meta.env.MODE === 'mock'

export async function getJson<T>(path: string, options: RequestOptions): Promise<T> {
  const params = options.params ?? {}
  if (isMock) {
    const { mockGet } = await import('./mock-api.ts')
    return mockGet<T>(path, params)
  }
  const query = new URLSearchParams(params).toString()
  const response = await fetch(query ? `${path}?${query}` : path, {
    headers: { Accept: 'application/json' },
    signal: AbortSignal.any([options.signal, AbortSignal.timeout(options.timeoutMs)]),
  })
  if (!response.ok) {
    throw new ApiError(response.status, `${path} answered HTTP ${response.status}`)
  }
  return (await response.json()) as T
}
