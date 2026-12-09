import { getJson } from '../api.ts'
import { formatPercent } from '../format.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { TopRoom } from '../types.ts'
import { withStaleMark } from './stale.ts'

// The work package fixes this element to the five most booked rooms of the last 7 days.
const DAYS = 7
const LIMIT = 5

function cell(className: string, text: string): HTMLTableCellElement {
  const element = document.createElement('td')
  element.className = className
  element.textContent = text
  return element
}

function row(room: TopRoom, rank: number): HTMLTableRowElement {
  const element = document.createElement('tr')

  const name = document.createElement('td')
  name.className = 'top-room'
  name.title = room.roomName
  const position = document.createElement('span')
  position.className = 'top-rank'
  position.textContent = String(rank)
  const label = document.createElement('span')
  label.className = 'top-name'
  label.textContent = room.roomName
  name.append(position, label)

  // Utilisation is a fraction of the booked time; null when the room has no booked time.
  const utilisation = document.createElement('td')
  const meter = document.createElement('span')
  meter.className = 'top-meter'
  const fill = document.createElement('span')
  fill.style.width = `${Math.min(room.utilisation ?? 0, 1) * 100}%`
  meter.append(fill)
  const percent = document.createElement('span')
  percent.className = 'top-percent'
  percent.textContent = formatPercent(room.utilisation)
  const wrapper = document.createElement('span')
  wrapper.className = 'top-utilisation'
  wrapper.append(meter, percent)
  utilisation.append(wrapper)

  element.append(name, cell('num', String(room.bookingCount)), cell('num', room.bookedHours.toFixed(1)), utilisation)
  return element
}

/** The Top Rooms table from GET /analytics/top-rooms, in the order analytics ranks them. */
export function topRooms(): Widget {
  const card = document.getElementById('top-rooms') as HTMLElement
  const body = document.getElementById('top-rooms-body') as HTMLElement
  const table = document.getElementById('top-rooms-table') as HTMLElement
  const note = document.getElementById('top-rooms-note') as HTMLElement

  return {
    source: 'analytics',
    // Not on occupancy-changed, like Booked vs Used: a reading barely moves 7-day utilisation.
    signals: ['bookings-changed'],
    load: (context: LoadContext) =>
      withStaleMark(card, context, async () => {
        const params: Record<string, string> = { days: String(DAYS), limit: String(LIMIT) }
        if (context.buildingId) {
          params.buildingId = context.buildingId
        }
        const rooms = await getJson<TopRoom[]>('/api/analytics/top-rooms', {
          params,
          signal: context.signal,
          timeoutMs: context.timeoutMs,
        })
        // Analytics ranks every room and fills the limit with rooms that have no booking in the window
        // (seen on a fresh system); those are not "most booked" and are left out.
        const booked = rooms.filter((room) => room.bookingCount > 0 || room.bookedHours > 0)
        body.replaceChildren(...booked.map((room, index) => row(room, index + 1)))
        table.hidden = booked.length === 0
        note.hidden = booked.length > 0
      }),
  }
}
