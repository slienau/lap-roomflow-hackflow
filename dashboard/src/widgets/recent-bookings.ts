import { getJson } from '../api.ts'
import type { BookingStatusFilter } from '../filter.ts'
import { formatBookingWindow } from '../format.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { Booking, BookingStatus, Room } from '../types.ts'
import { withStaleMark } from './stale.ts'

const LOOKBACK_HOURS = 24
const MILLIS_PER_HOUR = 3_600_000
const DEFAULT_VISIBLE = 5

const ICON = 'aria-hidden="true" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round"'

// Badge words and icons of the approved design (docs/design): a clock, a tick, a person crossed out, a circle struck through.
export const STATUS_DISPLAY: Record<BookingStatus, { label: string; className: string; icon: string }> = {
  CONFIRMED: {
    label: 'Confirmed',
    className: 'status-confirmed',
    icon: `<svg ${ICON} stroke-width="2.2"><circle cx="12" cy="12" r="8.5" /><path d="M12 7.5V12l3 2" /></svg>`,
  },
  CHECKED_IN: {
    label: 'Checked In',
    className: 'status-checked-in',
    icon: `<svg ${ICON} stroke-width="2.4" stroke-linejoin="round"><path d="M5 12.5l4.5 4.5L19 7.5" /></svg>`,
  },
  NO_SHOW: {
    label: 'No-Show',
    className: 'status-no-show',
    icon: `<svg ${ICON} stroke-width="2.2"><circle cx="10" cy="8" r="3.5" /><path d="M3 20c0-3.9 3.1-7 7-7" /><path d="M16 15l5 5" /><path d="M21 15l-5 5" /></svg>`,
  },
  CANCELLED: {
    label: 'Cancelled',
    className: 'status-cancelled',
    icon: `<svg ${ICON} stroke-width="2.2"><circle cx="12" cy="12" r="8.5" /><path d="M6 6l12 12" /></svg>`,
  },
}

export interface RoomsCatalog {
  widget: Widget
  /** True after `/api/rooms` has resolved at least once. */
  hasLoaded: () => boolean
  /** Looks up a room from the latest or previously observed catalog snapshot. */
  getRoom: (roomId: string) => Room | undefined
}

export interface RecentBookingsOptions {
  timeZone: string
  getBookingStatus: () => BookingStatusFilter
  hasRoomsLoaded: () => boolean
  getRoom: (roomId: string) => Room | undefined
  /** Called when `getBookings` has something new to say: after an answer, and after a failed load. */
  onChange: () => void
}

export interface RecentBookings {
  widget: Widget
  /** Draws the list again from the last answer, e.g. after Booking Status or rooms changed. */
  rerender: () => void
  /**
   * The bookings of the last answer (the last 24 hours and everything upcoming), for the other
   * elements that show a room's bookings. Null while Booking has not answered or its last load
   * failed: bookings that may be out of date are not handed on.
   */
  getBookings: () => Booking[] | null
}

/**
 * Loads rooms from catalog so Recent Bookings can show room names and honour the Building filter
 * without tying catalog availability to the booking widget's own error state.
 */
export function roomsCatalog(onUpdate: () => void): RoomsCatalog {
  // Retained across deletions so cancelled bookings of a deleted room keep showing its name.
  const knownRooms = new Map<string, Room>()
  let loaded = false

  return {
    hasLoaded: () => loaded,
    getRoom: (roomId: string) => knownRooms.get(roomId),
    widget: {
      source: 'catalog',
      async load(context: LoadContext): Promise<void> {
        const rooms = await getJson<Room[]>('/api/rooms', { signal: context.signal, timeoutMs: context.timeoutMs })
        for (const room of rooms) {
          knownRooms.set(room.id, room)
        }
        loaded = true
        onUpdate()
      },
    },
  }
}

function bookingBucket(startMs: number, endMs: number, nowMs: number): number {
  if (startMs <= nowMs && endMs > nowMs) {
    return 0
  }
  return startMs > nowMs ? 1 : 2
}

/**
 * Orders bookings by closeness to now so running and next-up demo bookings stay in the top rows:
 * ongoing (most recently started first), then upcoming (soonest first), then past (most recent first).
 */
function compareBookings(a: Booking, b: Booking, nowMs: number): number {
  const aStart = Date.parse(a.start)
  const aEnd = Date.parse(a.end)
  const bStart = Date.parse(b.start)
  const bEnd = Date.parse(b.end)
  const aBucket = bookingBucket(aStart, aEnd, nowMs)
  const bBucket = bookingBucket(bStart, bEnd, nowMs)
  if (aBucket !== bBucket) {
    return aBucket - bBucket
  }
  const createdDiff = Date.parse(b.createdAt) - Date.parse(a.createdAt)
  if (aBucket === 0) {
    return bStart - aStart || createdDiff
  }
  if (aBucket === 1) {
    return aStart - bStart || createdDiff
  }
  return bEnd - aEnd || bStart - aStart || createdDiff
}

/** One row as in the approved design: the time first, then the title with the room under it, then the badge. */
function rowFor(booking: Booking, room: Room | undefined, roomsLoaded: boolean, timeZone: string): HTMLLIElement {
  const item = document.createElement('li')
  item.className = 'booking-item'

  const when = formatBookingWindow(booking.start, booking.end, timeZone)
  const time = document.createElement('div')
  time.className = 'booking-time'
  time.textContent = when.time
  if (when.date) {
    const date = document.createElement('span')
    date.className = 'booking-date'
    date.textContent = when.date
    time.append(date)
  }

  const main = document.createElement('div')
  main.className = 'booking-main'

  const title = document.createElement('div')
  title.className = 'booking-title'
  title.textContent = booking.title
  title.title = booking.title

  const roomLine = document.createElement('div')
  roomLine.className = 'booking-room'
  roomLine.textContent = room?.name ?? (roomsLoaded ? 'Deleted Room' : 'Unknown Room')

  main.append(title, roomLine)

  const display = STATUS_DISPLAY[booking.status]
  const badge = document.createElement('span')
  badge.className = `booking-badge ${display.className}`
  badge.innerHTML = display.icon
  const label = document.createElement('span')
  label.textContent = display.label
  badge.append(label)

  item.append(time, main, badge)
  return item
}

/** Recent Bookings list from GET /api/bookings?from=… with live status badges. */
export function recentBookings(options: RecentBookingsOptions): RecentBookings {
  const card = document.getElementById('recent-bookings') as HTMLElement
  const list = document.getElementById('recent-bookings-list') as HTMLElement
  const empty = document.getElementById('recent-bookings-empty') as HTMLElement
  // Sits in the card header as in the approved design (docs/design).
  const toggle = document.getElementById('recent-bookings-toggle') as HTMLButtonElement

  let bookings: Booking[] = []
  // False until Booking has answered once: before that an empty list means "not known yet", so the
  // card must not say "No recent bookings." (e.g. when the rooms answer first, or Booking is down).
  let loaded = false
  // False again after a failed load, see getBookings.
  let current = false
  let lastBuildingId = ''
  let showAll = false

  function render(): void {
    if (!loaded) {
      return
    }
    const nowMs = Date.now()
    const roomsLoaded = options.hasRoomsLoaded()
    const statusFilter = options.getBookingStatus()
    const filtered = bookings
      .filter((booking) => {
        if (lastBuildingId && roomsLoaded && options.getRoom(booking.roomId)?.buildingId !== lastBuildingId) {
          return false
        }
        return statusFilter === '' || booking.status === statusFilter
      })
      .sort((a, b) => compareBookings(a, b, nowMs))

    const shown = showAll ? filtered : filtered.slice(0, DEFAULT_VISIBLE)
    list.replaceChildren(
      ...shown.map((booking) => rowFor(booking, options.getRoom(booking.roomId), roomsLoaded, options.timeZone)),
    )

    empty.hidden = filtered.length > 0
    if (filtered.length === 0) {
      empty.textContent = bookings.length > 0 ? 'No bookings match the current filter.' : 'No recent bookings.'
    }

    toggle.hidden = filtered.length <= DEFAULT_VISIBLE
    toggle.textContent = showAll ? 'Show Less' : `Show All (${filtered.length})`
    toggle.setAttribute('aria-expanded', String(showAll))
  }

  toggle.addEventListener('click', () => {
    showAll = !showAll
    render()
  })

  return {
    rerender: render,
    getBookings: () => (current ? bookings : null),
    widget: {
      source: 'booking',
      signals: ['bookings-changed'],
      load: (context: LoadContext) =>
        withStaleMark(card, context, async () => {
          const from = new Date(Date.now() - LOOKBACK_HOURS * MILLIS_PER_HOUR).toISOString()
          try {
            bookings = await getJson<Booking[]>('/api/bookings', {
              params: { from },
              signal: context.signal,
              timeoutMs: context.timeoutMs,
            })
          } catch (error) {
            // A round dropped on purpose (filter change) says nothing about Booking.
            if (!context.signal.aborted) {
              current = false
              options.onChange()
            }
            throw error
          }
          loaded = true
          current = true
          lastBuildingId = context.buildingId
          render()
          options.onChange()
        }),
    },
  }
}
