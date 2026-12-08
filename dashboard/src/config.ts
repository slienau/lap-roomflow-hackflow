// Runtime configuration comes from environment variables, never from this code: Nginx (container)
// or the Vite dev server serves them as /config.json (docs/services/dashboard.md).

export interface AppConfig {
  campusTimezone: string
  refreshMs: number
}

// The assignment allows a refresh every 5 to 10 seconds; other values are clamped to that range.
const SPEC_MIN_REFRESH_MS = 5_000
const SPEC_MAX_REFRESH_MS = 10_000

/** Parses an ISO-8601 duration such as PT5S or PT1M30S into milliseconds; null when it is not one. */
export function parseDuration(value: string): number | null {
  const match = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/.exec(value)
  if (!match || match.slice(1).every((part) => part === undefined)) {
    return null
  }
  const [hours, minutes, seconds] = match.slice(1).map((part) => Number(part ?? 0))
  return ((hours * 60 + minutes) * 60 + seconds) * 1000
}

export async function loadConfig(): Promise<AppConfig> {
  const response = await fetch('/config.json', { cache: 'no-store' })
  if (!response.ok) {
    throw new Error(`/config.json answered HTTP ${response.status}`)
  }
  const raw = (await response.json()) as { campusTimezone?: unknown; refreshInterval?: unknown }
  const interval = typeof raw.refreshInterval === 'string' ? parseDuration(raw.refreshInterval) : null
  if (typeof raw.campusTimezone !== 'string' || interval === null) {
    throw new Error('/config.json needs campusTimezone and refreshInterval (ISO-8601 duration)')
  }
  const refreshMs = Math.min(Math.max(interval, SPEC_MIN_REFRESH_MS), SPEC_MAX_REFRESH_MS)
  if (refreshMs !== interval) {
    console.warn(`DASHBOARD_REFRESH_INTERVAL ${raw.refreshInterval} is outside 5 to 10 s; using ${refreshMs} ms`)
  }
  return { campusTimezone: raw.campusTimezone, refreshMs }
}
