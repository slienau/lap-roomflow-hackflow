import { getJson } from '../api.ts'
import { formatPercent, formatTime } from '../format.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { RoomOccupancy } from '../types.ts'

/** What the Live Occupancy list says about a room. */
export type RoomState = 'occupied' | 'free' | 'no-signal'

/** '' shows every room. */
export type RoomStatus = '' | RoomState

export interface LiveOccupancy {
  widget: Widget
  /**
   * Draws the list again from the last answer, e.g. after the Room Status filter changed. Returns
   * true when a room's state differs from the previous drawing, which without new data means a
   * reading just aged into No Signal.
   */
  rerender: () => boolean
  /** Milliseconds since the list was last drawn, from data or by rerender. */
  sinceLastDraw: () => number
}

// Colour levels of the work package: green under 50 %, amber 50–90 %, red over 90 %.
const MID_LEVEL = 0.5
const HIGH_LEVEL = 0.9

const ROW_TEMPLATE = `
  <span class="room-icon">
    <svg class="icon-occupied" role="img" aria-label="Occupied" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><circle cx="12" cy="8" r="3.5" /><path d="M5 20c0-3.9 3.1-7 7-7s7 3.1 7 7" /></svg>
    <svg class="icon-free" role="img" aria-label="Free" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M6 21V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v17" /><path d="M4 21h16" /><path d="M14.5 12v.5" /></svg>
    <svg class="icon-no-signal" role="img" aria-label="No Signal" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M2 8.8a15 15 0 0 1 4.2-2.6" /><path d="M10.7 5.1A15 15 0 0 1 22 8.8" /><path d="M5 12.6a10 10 0 0 1 5.2-2.6" /><path d="M8.5 16.4a5 5 0 0 1 7 0" /><path d="M12 20h.01" /><path d="M3 3l18 18" /></svg>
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

/**
 * The room's state at `now`. A reading at least `staleAfterMs` old (3 × SIMULATOR_INTERVAL) is no
 * longer trusted: the same rule analytics uses for roomsOccupiedNow, so the counters match that KPI.
 * A room without any reading yet has no signal either.
 */
export function roomState(room: RoomOccupancy, now: number, staleAfterMs: number): RoomState {
  const readingAt = room.readingAt === null ? Number.NaN : Date.parse(room.readingAt)
  if (Number.isNaN(readingAt) || now - readingAt >= staleAfterMs) {
    return 'no-signal'
  }
  return room.peopleCount >= 1 ? 'occupied' : 'free'
}

function level(ratio: number): string {
  if (ratio > HIGH_LEVEL) {
    return 'is-high'
  }
  return ratio >= MID_LEVEL ? 'is-mid' : 'is-low'
}

/** The Live Occupancy card: one row per room from GET /analytics/occupancy, plus the three counters. */
export function liveOccupancy(getRoomStatus: () => RoomStatus, staleAfterMs: number, campusTimezone: string): LiveOccupancy {
  const list = document.getElementById('room-list') as HTMLElement
  const empty = document.getElementById('room-list-empty') as HTMLElement
  const countOccupied = document.getElementById('count-occupied') as HTMLElement
  const countFree = document.getElementById('count-free') as HTMLElement
  const countNoSignal = document.getElementById('count-no-signal') as HTMLElement
  // Rows are kept per room and updated in place, so the bars move instead of being redrawn.
  const rows = new Map<string, HTMLElement>()
  let rooms: RoomOccupancy[] = []
  // Until analytics has answered once there is nothing to draw: the counters keep their '–' instead
  // of claiming the campus has no rooms. An empty answer is a real result, hence a flag.
  let loaded = false
  // Room states of the previous drawing, to tell the caller when time alone changed one.
  let drawnStates = ''
  let drawnAt = 0

  function part(row: HTMLElement, name: string): HTMLElement {
    return row.querySelector(`[data-part="${name}"]`) as HTMLElement
  }

  function rowFor(room: RoomOccupancy, state: RoomState): HTMLElement {
    let row = rows.get(room.roomId)
    if (!row) {
      row = document.createElement('div')
      row.innerHTML = ROW_TEMPLATE
      rows.set(room.roomId, row)
    }
    const noSignal = state === 'no-signal'
    // No ratio (analytics could not compute one) and no signal (the count is out of date) draw an empty bar.
    const ratio = noSignal ? 0 : Math.min(room.occupancyRatio ?? 0, 1)
    row.className = `room ${level(ratio)}${noSignal ? ' is-no-signal' : state === 'occupied' ? ' is-occupied' : ''}`
    // The exact percentage stays one hover away (docs/design).
    const segment = segmentSize(room.capacity)
    let detail = `${formatPercent(ratio)} occupied`
    if (room.readingAt === null) {
      detail = 'no reading yet'
    } else if (noSignal) {
      detail = `no signal, last reading at ${formatTime(new Date(room.readingAt), campusTimezone)}`
    }
    row.title = `${room.roomName}: ${detail}. One segment is ${segment} ${segment === 1 ? 'person' : 'people'}.`
    part(row, 'name').textContent = room.roomName
    const tag = part(row, 'tag')
    // One tag per row: No Signal replaces Nearly Full, because an old count says nothing about now.
    tag.textContent = noSignal ? 'No Signal' : 'Nearly Full'
    tag.classList.toggle('is-warning', noSignal)
    tag.classList.toggle('is-off', !noSignal && ratio <= HIGH_LEVEL)
    part(row, 'bar').style.width = `${ratio * 100}%`
    part(row, 'track').style.setProperty('--segment', `${(segment / room.capacity) * 100}%`)
    part(row, 'people').textContent = noSignal ? '–' : String(room.peopleCount)
    part(row, 'capacity').textContent = String(room.capacity)
    return row
  }

  function render(): boolean {
    if (!loaded) {
      return false
    }
    // Judged at drawing time, so a room turns to No Signal even while analytics keeps answering.
    const now = Date.now()
    const states = new Map(rooms.map((room) => [room.roomId, roomState(room, now, staleAfterMs)]))
    const count = (state: RoomState) => [...states.values()].filter((value) => value === state).length
    countOccupied.textContent = String(count('occupied'))
    countFree.textContent = String(count('free'))
    countNoSignal.textContent = String(count('no-signal'))

    const status = getRoomStatus()
    const shown = rooms
      .filter((room) => status === '' || states.get(room.roomId) === status)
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
    list.append(...shown.map((room) => rowFor(room, states.get(room.roomId) ?? 'no-signal')))
    empty.hidden = shown.length > 0
    const signature = rooms.map((room) => `${room.roomId}:${states.get(room.roomId)}`).join(',')
    const changed = signature !== drawnStates
    drawnStates = signature
    drawnAt = Date.now()
    return changed
  }

  return {
    rerender: render,
    sinceLastDraw: () => Date.now() - drawnAt,
    widget: {
      source: 'analytics',
      signals: ['occupancy-changed'],
      async load(context: LoadContext): Promise<void> {
        const params: Record<string, string> = context.buildingId ? { buildingId: context.buildingId } : {}
        try {
          rooms = await getJson<RoomOccupancy[]>('/api/analytics/occupancy', { params, signal: context.signal, timeoutMs: context.timeoutMs })
          loaded = true
          render()
          list.classList.remove('is-stale')
        } catch (error) {
          // A round dropped on purpose (filter change) is not a failure and must not dim the list.
          if (!context.signal.aborted) {
            list.classList.add('is-stale')
            // Redraw from the last answer anyway: its readings keep ageing, so during an analytics
            // outage the rooms turn No Signal once they pass the threshold.
            render()
          }
          throw error
        }
      },
    },
  }
}
