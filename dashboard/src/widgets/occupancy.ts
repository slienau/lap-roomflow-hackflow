import { getJson } from '../api.ts'
import { formatPercent, formatTime } from '../format.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { Booking, Building, Room, RoomOccupancy } from '../types.ts'
import { STATUS_DISPLAY } from './recent-bookings.ts'

/** What the Live Occupancy list says about a room. */
export type RoomState = 'occupied' | 'free' | 'no-signal'

/** '' shows every room. */
export type RoomStatus = '' | RoomState

export interface LiveOccupancyOptions {
  getRoomStatus: () => RoomStatus
  /** How old a reading may get before its room has no signal: 3 × SIMULATOR_INTERVAL. */
  staleAfterMs: number
  timeZone: string
  /** What catalog and booking say about a room, from the data the page loads anyway. */
  getBuilding: (buildingId: string) => Building | undefined
  getRoom: (roomId: string) => Room | undefined
  /** The bookings of the last 24 hours and the upcoming ones; null while Booking's data is not current. */
  getBookings: () => Booking[] | null
}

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
    <svg class="icon-no-signal" role="img" aria-label="No Signal" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M2 8.8a15 15 0 0 1 4.2-2.6" /><path d="M10.7 5.1A15 15 0 0 1 22 8.8" /><path d="M5 12.6a10 10 0 0 1 5.2-2.6" /><path d="M8.5 16.4a5 5 0 0 1 7 0" /><path d="M12 20h.01" /><path d="M3 3l18 18" /></svg>
  </span>
  <span class="room-name"><span data-part="name"></span><span class="room-tag is-off" data-part="tag">Nearly Full</span></span>
  <span class="room-bar" data-part="track"><span data-part="bar"></span></span>
  <span class="room-note" data-part="note" hidden></span>
  <span class="room-count"><strong data-part="people"></strong> / <span data-part="capacity"></span></span>`

/** What a compact row can say where a bar would end. */
type Note = 'entered' | 'awaiting' | 'no-show'

// The two booking notes carry the icons of the same statuses in Recent Bookings.
const NOTES: Record<Note, { label: string; icon: string }> = {
  entered: {
    label: 'Just Entered',
    icon: '<svg aria-hidden="true" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"><path d="M14 4h5v16h-5" /><path d="M4 12h10" /><path d="M10 8l4 4-4 4" /></svg>',
  },
  awaiting: { label: 'Awaiting Check-In', icon: STATUS_DISPLAY.CONFIRMED.icon },
  'no-show': { label: 'No-Show', icon: STATUS_DISPLAY.NO_SHOW.icon },
}

/** What the bookings say about one room right now. */
interface RoomBookings {
  /** The booking that covers now and holds the room: `CONFIRMED` or `CHECKED_IN`. */
  running?: Booking
  /** A booking that covers now but was marked as a no-show, so it holds the room no longer. */
  noShow?: Booking
}

function bookingsByRoom(bookings: Booking[], now: number): Map<string, RoomBookings> {
  const byRoom = new Map<string, RoomBookings>()
  for (const booking of bookings) {
    if (Date.parse(booking.start) > now || now >= Date.parse(booking.end)) {
      continue
    }
    const entry = byRoom.get(booking.roomId) ?? {}
    if (booking.status === 'CONFIRMED' || booking.status === 'CHECKED_IN') {
      entry.running = booking
    } else if (booking.status === 'NO_SHOW') {
      entry.noShow = booking
    }
    byRoom.set(booking.roomId, entry)
  }
  return byRoom
}

// A bar is split into at most this many segments.
const MAX_SEGMENTS = 12

// A room changes lists only after this many readings in a row say so. One reading with people in an
// empty room (someone passing through) then shows in its compact row, and the lists stay as they are.
const STEADY_READINGS = 2

/** Where a room is listed. */
interface Placement {
  /** With the rooms in use, as a row with a bar; otherwise in the compact list. */
  inUse: boolean
  /** How many readings in a row have said the opposite. */
  against: number
  /** The reading counted last, so a redraw or a second request for the same reading counts once. */
  readingAt: string | null
}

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

/**
 * Makes `rows` the children of `container`, in that order, and moves only what is out of place. A
 * row that is inserted again starts without a transition, so its bar would jump to the new width;
 * a row that is left alone glides there.
 */
function arrange(container: HTMLElement, rows: HTMLElement[]): void {
  const wanted = new Set<Element>(rows)
  for (const child of [...container.children]) {
    if (!wanted.has(child)) {
      child.remove()
    }
  }
  rows.forEach((row, index) => {
    const current = container.children[index]
    if (current !== row) {
      container.insertBefore(row, current ?? null)
    }
  })
}

/** Where a row was drawn before a redraw: its list, and its top edge measured from `frame`. */
interface Spot {
  list: Element | null
  top: number
}

/** A row's top edge measured from `frame`, so a page that scrolls during a redraw does not count as a move. */
function topIn(frame: HTMLElement, row: HTMLElement): number {
  return row.getBoundingClientRect().top - frame.getBoundingClientRect().top
}

function spots(frame: HTMLElement, rows: Iterable<HTMLElement>): Map<HTMLElement, Spot> {
  const found = new Map<HTMLElement, Spot>()
  for (const row of rows) {
    if (row.isConnected) {
      found.set(row, { list: row.parentElement, top: topIn(frame, row) })
    }
  }
  return found
}

/**
 * Gives a redraw one motion (docs/design): a row whose place in its list changed slides there from
 * where it was, and a row that is new in its list fades in. The duration is --motion in style.css,
 * the same as for the bars, so nothing here sets a time.
 */
function settle(frame: HTMLElement, rows: HTMLElement[], before: Map<HTMLElement, Spot>): void {
  // Switch the slide off first: a row still on its way from the last redraw would otherwise be
  // measured somewhere in between.
  for (const row of rows) {
    row.style.transition = 'none'
    row.style.transform = ''
  }
  const offsets = rows.map((row) => {
    const spot = before.get(row)
    return spot !== undefined && spot.list === row.parentElement ? spot.top - topIn(frame, row) : null
  })
  rows.forEach((row, index) => {
    const offset = offsets[index]
    if (offset === null) {
      row.classList.add('is-entering')
    } else if (Math.abs(offset) >= 1) {
      // Put the row back where it was ...
      row.style.transform = `translateY(${offset}px)`
    }
  })
  // ... let the browser take that in, then let go: the transition of .room carries each row home.
  void document.body.offsetHeight
  for (const row of rows) {
    row.style.transition = ''
    row.style.transform = ''
  }
}

/**
 * The Live Occupancy card from GET /analytics/occupancy: the rooms in use as rows with a bar, the
 * other rooms as compact rows below them (docs/design), plus the three counters.
 */
export function liveOccupancy(options: LiveOccupancyOptions): LiveOccupancy {
  const { getRoomStatus, staleAfterMs, timeZone } = options
  const lists = document.getElementById('rooms') as HTMLElement
  const list = document.getElementById('room-list') as HTMLElement
  const compactList = document.getElementById('room-list-compact') as HTMLElement
  const hint = document.getElementById('room-list-hint') as HTMLElement
  const empty = document.getElementById('room-list-empty') as HTMLElement
  const countOccupied = document.getElementById('count-occupied') as HTMLElement
  const countFree = document.getElementById('count-free') as HTMLElement
  const countNoSignal = document.getElementById('count-no-signal') as HTMLElement
  // Rows are kept per room and updated in place, so the bars move instead of being redrawn.
  const rows = new Map<string, HTMLElement>()
  // Which list each room is in: with a bar, as a room in use, or in the compact list.
  let placements = new Map<string, Placement>()
  let rooms: RoomOccupancy[] = []
  // Until analytics has answered once there is nothing to draw: the counters keep their '–' instead
  // of claiming the campus has no rooms. An empty answer is a real result, hence a flag.
  let loaded = false

  function part(row: HTMLElement, name: string): HTMLElement {
    return row.querySelector(`[data-part="${name}"]`) as HTMLElement
  }

  /** Sorts the rooms of a new answer into the two lists. */
  function place(now: number): void {
    const placed = new Map<string, Placement>()
    for (const room of rooms) {
      const state = roomState(room, now, staleAfterMs)
      // A room seen for the first time goes where its reading puts it.
      const placement = placements.get(room.roomId) ?? { inUse: state === 'occupied', against: 0, readingAt: room.readingAt }
      // A room without a signal stays where it was: an old count says nothing about now.
      if (state !== 'no-signal' && room.readingAt !== placement.readingAt) {
        placement.against = (state === 'occupied') === placement.inUse ? 0 : placement.against + 1
        if (placement.against >= STEADY_READINGS) {
          placement.inUse = !placement.inUse
          placement.against = 0
        }
        placement.readingAt = room.readingAt
      }
      placed.set(room.roomId, placement)
    }
    placements = placed
  }

  /** `booked` is what the bookings say about the room; null while they are not known. */
  function rowFor(room: RoomOccupancy, state: RoomState, compact: boolean, booked: RoomBookings | null): HTMLElement {
    let row = rows.get(room.roomId)
    if (!row) {
      row = document.createElement('div')
      row.innerHTML = ROW_TEMPLATE
      rows.set(room.roomId, row)
    }
    const noSignal = state === 'no-signal'
    // No ratio (analytics could not compute one) and no signal (the count is out of date) draw an empty bar.
    const ratio = noSignal ? 0 : Math.min(room.occupancyRatio ?? 0, 1)
    row.className = `room ${level(ratio)}${noSignal ? ' is-no-signal' : state === 'occupied' ? ' is-occupied' : ''}${compact ? ' is-compact' : ''}`
    // The exact percentage stays one hover away (docs/design).
    const segment = segmentSize(room.capacity)
    let detail = `${formatPercent(ratio)} occupied`
    if (room.readingAt === null) {
      detail = 'no reading yet'
    } else if (noSignal) {
      detail = `no signal, last reading at ${formatTime(new Date(room.readingAt), timeZone)}`
    }
    // Where its bar would end, a compact row says what an empty bar could not. People there were
    // reported once so far, and place() moves the room up if the next reading still has them. An
    // empty room may have a booking that waits for its check-in, or one that nobody came to.
    let note: Note | undefined
    if (compact && state === 'occupied') {
      note = 'entered'
    } else if (compact && state === 'free' && booked?.running?.status === 'CONFIRMED') {
      note = 'awaiting'
    } else if (compact && state === 'free' && booked?.noShow !== undefined && booked.running === undefined) {
      note = 'no-show'
    }
    const noteElement = part(row, 'note')
    if (noteElement.dataset.note !== (note ?? '')) {
      noteElement.dataset.note = note ?? ''
      noteElement.className = `room-note${note ? ` is-${note}` : ''}`
      // Fixed markup from NOTES, no data from an answer.
      noteElement.innerHTML = note ? `${NOTES[note].icon}${NOTES[note].label}` : ''
    }
    noteElement.hidden = note === undefined
    // A compact row has no bar, so nothing to say about its segments.
    if (note === 'entered') {
      row.title = `${room.roomName}: ${detail}. Just entered: the room moves up to the rooms in use if the next reading still has people.`
    } else if (compact) {
      row.title = `${room.roomName}: ${detail}.`
    } else {
      row.title = `${room.roomName}: ${detail}. One segment is ${segment} ${segment === 1 ? 'person' : 'people'}.`
    }
    part(row, 'name').textContent = room.roomName
    const tag = part(row, 'tag')
    const nearlyFull = !noSignal && ratio > HIGH_LEVEL
    // A room in use that no running booking holds. Known only while the bookings are.
    const unbooked = !compact && state === 'occupied' && booked !== null && booked.running === undefined
    // One tag per row: No Signal replaces Nearly Full, because an old count says nothing about now,
    // and both come before No Booking.
    tag.textContent = noSignal ? 'No Signal' : unbooked && !nearlyFull ? 'No Booking' : 'Nearly Full'
    tag.classList.toggle('is-warning', noSignal)
    tag.classList.toggle('is-plain', unbooked && !nearlyFull)
    tag.classList.toggle('is-off', !noSignal && !nearlyFull && !unbooked)
    part(row, 'bar').style.width = `${ratio * 100}%`
    part(row, 'track').style.setProperty('--segment', `${(segment / room.capacity) * 100}%`)
    part(row, 'people').textContent = noSignal ? '–' : String(room.peopleCount)
    part(row, 'capacity').textContent = String(room.capacity)
    return row
  }

  function render(): void {
    if (!loaded) {
      return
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
    const before = spots(lists, rows.values())
    const bookings = options.getBookings()
    const byRoom = bookings === null ? null : bookingsByRoom(bookings, now)
    const rowsOf = (compact: boolean) =>
      shown
        .filter((room) => (placements.get(room.roomId)?.inUse ?? false) !== compact)
        .map((room) => rowFor(room, states.get(room.roomId) ?? 'no-signal', compact, byRoom === null ? null : (byRoom.get(room.roomId) ?? {})))
    const barRows = rowsOf(false)
    const compactRows = rowsOf(true)
    arrange(list, barRows)
    arrange(compactList, compactRows)
    // With every room in the compact list, the card has no bar at all; say where they will appear.
    hint.hidden = !(status === '' && barRows.length === 0 && compactRows.length > 0)
    settle(lists, [...barRows, ...compactRows], before)
    // Rooms that left the answer (deleted, or outside the building) lose their row for good.
    const knownIds = new Set(rooms.map((room) => room.roomId))
    for (const roomId of [...rows.keys()]) {
      if (!knownIds.has(roomId)) {
        rows.delete(roomId)
      }
    }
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
          loaded = true
          place(Date.now())
          render()
          lists.classList.remove('is-stale')
        } catch (error) {
          // A round dropped on purpose (filter change) is not a failure and must not dim the list.
          if (!context.signal.aborted) {
            lists.classList.add('is-stale')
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
