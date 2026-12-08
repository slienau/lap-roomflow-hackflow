// Development only (`npm run dev:mock`): answers API paths from mock/*.json, which hold exactly the
// response shapes of docs/services/analytics.md and catalog.md.

const files = import.meta.glob<unknown>('../mock/*.json', { eager: true, import: 'default' })

// Set from the browser console to test the error banner and its recovery without a reload:
//   sessionStorage.setItem('mockFail', 'analytics')   then   sessionStorage.removeItem('mockFail')
const FAIL_KEY = 'mockFail'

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
  const buildingId = params.buildingId
  if (buildingId && Array.isArray(data)) {
    const rows = data as { buildingId?: string }[]
    return rows.filter((row) => row.buildingId === undefined || row.buildingId === buildingId) as T
  }
  return data as T
}
