import { getJson } from '../api.ts'
import { formatPercent } from '../format.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { RoomOccupancy } from '../types.ts'

/** '' shows every room. */
export type RoomStatus = '' | 'occupied' | 'free'

export interface LiveOccupancy {
  widget: Widget
  /** Draws the list again from the last answer, e.g. after the Room Status filter changed. */
  rerender: () => void
}

// Colour levels of the work package: green under 50 %, amber 50–90 %, red over 90 %.
const MID_LEVEL = 0.5
const HIGH_LEVEL = 0.9

const ROW_TEMPLATE = `
  <span class="room-icon">
    <svg class="icon-occupied" role="img" aria-label="Occupied" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><circle cx="12" cy="8" r="3.5" /><path d="M5 20c0-3.9 3.1-7 7-7s7 3.1 7 7" /></svg>
    <svg class="icon-free" role="img" aria-label="Free" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M6 21V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v17" /><path d="M4 21h16" /><path d="M14.5 12v.5" /></svg>
  </span>
  <span class="room-name"><span data-part="name"></span><span class="room-tag is-off" data-part="tag">Nearly Full</span></span>
  <span class="room-bar" data-part="track"><span data-part="bar"></span></span>
  <span class="room-count"><strong data-part="people"></strong> / <span data-part="capacity"></span></span>`

// A bar is split into at most this many segments.
const MAX_SEGMENTS = 12

/**
 * People per bar segment: the smallest round number (1, 2, 5, 10, 20, 25, 50, …) that splits the
 * capacity into at most MAX_SEGMENTS, so the dividers stand for real head counts.
 */
function segmentSize(capacity: number): number {
  for (let magnitude = 1; ; magnitude *= 10) {
    for (const factor of [1, 2, 2.5, 5]) {
      const size = factor * magnitude
      if (Number.isInteger(size) && capacity / size <= MAX_SEGMENTS) {
        return size
      }
    }
  }
}

function isOccupied(room: RoomOccupancy): boolean {
  return room.peopleCount >= 1
}

function level(ratio: number): string {
  if (ratio > HIGH_LEVEL) {
    return 'is-high'
  }
  return ratio >= MID_LEVEL ? 'is-mid' : 'is-low'
}

/** The Live Occupancy card: one row per room from GET /analytics/occupancy, plus the two counters. */
export function liveOccupancy(getRoomStatus: () => RoomStatus): LiveOccupancy {
  const list = document.getElementById('room-list') as HTMLElement
  const empty = document.getElementById('room-list-empty') as HTMLElement
  const countOccupied = document.getElementById('count-occupied') as HTMLElement
  const countFree = document.getElementById('count-free') as HTMLElement
  // Rows are kept per room and updated in place, so the bars move instead of being redrawn.
  const rows = new Map<string, HTMLElement>()
  let rooms: RoomOccupancy[] = []

  function part(row: HTMLElement, name: string): HTMLElement {
    return row.querySelector(`[data-part="${name}"]`) as HTMLElement
  }

  function rowFor(room: RoomOccupancy): HTMLElement {
    let row = rows.get(room.roomId)
    if (!row) {
      row = document.createElement('div')
      row.innerHTML = ROW_TEMPLATE
      rows.set(room.roomId, row)
    }
    // No ratio (analytics could not compute one) draws an empty bar.
    const ratio = Math.min(room.occupancyRatio ?? 0, 1)
    row.className = `room ${level(ratio)}${isOccupied(room) ? ' is-occupied' : ''}`
    // The exact percentage stays one hover away (docs/design).
    const segment = segmentSize(room.capacity)
    const state = room.readingAt === null ? 'no reading yet' : `${formatPercent(ratio)} occupied`
    row.title = `${room.roomName}: ${state}. One segment is ${segment} ${segment === 1 ? 'person' : 'people'}.`
    part(row, 'name').textContent = room.roomName
    part(row, 'tag').classList.toggle('is-off', ratio <= HIGH_LEVEL)
    part(row, 'bar').style.width = `${ratio * 100}%`
    part(row, 'track').style.setProperty('--segment', `${(segment / room.capacity) * 100}%`)
    part(row, 'people').textContent = String(room.peopleCount)
    part(row, 'capacity').textContent = String(room.capacity)
    return row
  }

  function render(): void {
    const occupied = rooms.filter(isOccupied).length
    countOccupied.textContent = String(occupied)
    countFree.textContent = String(rooms.length - occupied)

    const status = getRoomStatus()
    const shown = rooms
      .filter((room) => status === '' || (status === 'occupied') === isOccupied(room))
      .sort((a, b) => a.roomName.localeCompare(b.roomName, 'en', { numeric: true }))
    const shownIds = new Set(shown.map((room) => room.roomId))
    for (const [roomId, row] of rows) {
      if (!shownIds.has(roomId)) {
        row.remove()
      }
    }
    // Rooms that left the answer (deleted, or outside the building) lose their row for good.
    const knownIds = new Set(rooms.map((room) => room.roomId))
    for (const roomId of [...rows.keys()]) {
      if (!knownIds.has(roomId)) {
        rows.delete(roomId)
      }
    }
    list.append(...shown.map(rowFor))
    empty.hidden = shown.length > 0
  }

  return {
    rerender: render,
    widget: {
      source: 'analytics',
      async load(context: LoadContext): Promise<void> {
        const params: Record<string, string> = context.buildingId ? { buildingId: context.buildingId } : {}
        try {
          rooms = await getJson<RoomOccupancy[]>('/api/analytics/occupancy', { params, signal: context.signal, timeoutMs: context.timeoutMs })
          render()
          list.classList.remove('is-stale')
        } catch (error) {
          // A round dropped on purpose (filter change) is not a failure and must not dim the list.
          if (!context.signal.aborted) {
            list.classList.add('is-stale')
          }
          throw error
        }
      },
    },
  }
}
