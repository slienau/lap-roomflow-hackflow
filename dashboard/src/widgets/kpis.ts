import { getJson } from '../api.ts'
import { formatPercent } from '../format.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { Kpis } from '../types.ts'

function byId(id: string): HTMLElement {
  return document.getElementById(id) as HTMLElement
}

/** The four KPI tiles from GET /analytics/kpis. `describeSelection` says which buildings the figures cover. */
export function kpiTiles(describeSelection: () => string): Widget {
  const row = byId('kpis')
  return {
    source: 'analytics',
    signals: ['occupancy-changed', 'bookings-changed'],
    async load(context: LoadContext): Promise<void> {
      const params: Record<string, string> = context.buildingId ? { buildingId: context.buildingId } : {}
      try {
        const kpis = await getJson<Kpis>('/api/analytics/kpis', { params, signal: context.signal, timeoutMs: context.timeoutMs })
        byId('kpi-rooms').textContent = String(kpis.rooms)
        byId('kpi-rooms-sub').textContent = describeSelection()
        byId('kpi-bookings').textContent = String(kpis.bookingsToday)
        byId('kpi-occupied').textContent = String(kpis.roomsOccupiedNow)
        byId('kpi-occupied-sub').textContent =
          kpis.rooms > 0 ? `${formatPercent(kpis.roomsOccupiedNow / kpis.rooms)} of ${kpis.rooms} rooms` : ''
        byId('kpi-no-show').textContent = formatPercent(kpis.noShowRate7d)
        byId('campus-line').textContent = `${kpis.roomsOccupiedNow} of ${kpis.rooms} rooms in use.`
        row.classList.remove('is-stale')
      } catch (error) {
        // Keep the last figures on screen, dimmed, and let the poller report the failure. A round
        // that was dropped on purpose (filter change) is not a failure and must not dim them.
        if (!context.signal.aborted) {
          row.classList.add('is-stale')
        }
        throw error
      }
    },
  }
}
