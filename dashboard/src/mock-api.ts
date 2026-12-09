// Development only (`npm run dev:mock`): answers API paths from mock/*.json, which hold exactly the
// response shapes of docs/services/analytics.md and catalog.md.

const files = import.meta.glob<unknown>('../mock/*.json', { eager: true, import: 'default' })

// Set from the browser console to test the error banner and its recovery without a reload:
//   sessionStorage.setItem('mockFail', 'analytics')   then   sessionStorage.removeItem('mockFail')
const FAIL_KEY = 'mockFail'

interface MockReading {
  readingAt: string | null
}

/**
 * The mock readings carry fixed timestamps, which would all look stale (No Signal) a few seconds
 * later. Shift them so the newest reading is from now; older ones keep their distance to it, so a
 * room the file dates back stays No Signal.
 */
function asIfReadNow(rows: MockReading[]): MockReading[] {
  const times = rows.flatMap((row) => (row.readingAt === null ? [] : [Date.parse(row.readingAt)]))
  const shift = Date.now() - Math.max(...times)
  return rows.map((row) =>
    row.readingAt === null ? row : { ...row, readingAt: new Date(Date.parse(row.readingAt) + shift).toISOString() },
  )
}

export function mockGet<T>(path: string, params: Record<string, string>): T {
  const source = path.startsWith('/api/analytics/') ? 'analytics' : path.startsWith('/api/bookings') ? 'booking' : 'catalog'
  if (sessionStorage.getItem(FAIL_KEY) === source) {
    throw new Error(`Mock failure for ${path}`)
  }
  const name = path.replace('/api/analytics/', '').replace('/api/', '')
  const data = files[`../mock/${name}.json`]
  if (data === undefined) {
    throw new Error(`No mock file for ${path}`)
  }
  if (!Array.isArray(data)) {
    return data as T
  }
  let rows = (name === 'occupancy' ? asIfReadNow(data as MockReading[]) : data) as { buildingId?: string }[]
  const buildingId = params.buildingId
  if (buildingId) {
    rows = rows.filter((row) => row.buildingId === undefined || row.buildingId === buildingId)
  }
  const limit = Number(params.limit)
  return (limit > 0 ? rows.slice(0, limit) : rows) as T
}
