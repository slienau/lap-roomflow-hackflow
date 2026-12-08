import { getJson } from '../api.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { Kpis } from '../types.ts'

/**
 * Stand-in for the KPI tiles: shows the four key figures as one line of text, so polling, the
 * building filter and the error banner can be checked end to end. The KPI tiles replace it.
 */
export function kpiProbe(card: HTMLElement, line: HTMLElement): Widget {
  return {
    source: 'analytics',
    async load(context: LoadContext): Promise<void> {
      const params: Record<string, string> = context.buildingId ? { buildingId: context.buildingId } : {}
      try {
        const kpis = await getJson<Kpis>('/api/analytics/kpis', { params, signal: context.signal, timeoutMs: context.timeoutMs })
        const noShow = kpis.noShowRate7d === null ? '–' : `${Math.round(kpis.noShowRate7d * 100)} %`
        line.textContent =
          `Rooms ${kpis.rooms} · Bookings Today ${kpis.bookingsToday} · ` +
          `Rooms Occupied Now ${kpis.roomsOccupiedNow} · No-Show Rate ${noShow}`
        card.classList.remove('is-stale')
      } catch (error) {
        // Keep the last figures on screen, dimmed, and let the poller report the failure.
        card.classList.add('is-stale')
        throw error
      }
    },
  }
}
