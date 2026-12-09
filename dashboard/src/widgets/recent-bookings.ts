import { getJson } from '../api.ts'
import type { BookingStatusFilter } from '../filter.ts'
import { formatBookingWindow } from '../format.ts'
import type { LoadContext, Widget } from '../poller.ts'
import type { Booking, BookingStatus, Room } from '../types.ts'
import { withStaleMark } from './stale.ts'

const LOOKBACK_HOURS = 24
const MILLIS_PER_HOUR = 3_600_000
const DEFAULT_VISIBLE = 5

const STATUS_DISPLAY: Record<BookingStatus, { label: string; className: string }> = {
  CONFIRMED: { label: 'Confirmed', className: 'status-confirmed' },
  CHECKED_IN: { label: 'Checked In', className: 'status-checked-in' },
  NO_SHOW: { label: 'No-Show', className: 'status-no-show' },
  CANCELLED: { label: 'Cancelled', className: 'status-cancelled' },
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
}

export interface RecentBookings {
  widget: Widget
  /** Draws the list again from the last answer, e.g. after Booking Status or rooms changed. */
  rerender: () => void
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

function rowFor(booking: Booking, room: Room | undefined, roomsLoaded: boolean, timeZone: string): HTMLLIElement {
  const item = document.createElement('li')
  item.className = 'booking-item'

  const main = document.createElement('div')
  main.className = 'booking-main'

  const title = document.createElement('div')
  title.className = 'booking-title'
  title.textContent = booking.title
  title.title = booking.title

  const roomName = room?.name ?? (roomsLoaded ? 'Deleted Room' : 'Unknown Room')
  const windowLabel = formatBookingWindow(booking.start, booking.end, timeZone)
  const meta = document.createElement('div')
  meta.className = 'booking-meta'
  meta.textContent = `${roomName} · ${windowLabel} · ${booking.organizer}`
  meta.title = meta.textContent

  main.append(title, meta)

  const badge = document.createElement('span')
  const display = STATUS_DISPLAY[booking.status]
  badge.className = `booking-badge ${display.className}`
  badge.textContent = display.label

  item.append(main, badge)
  return item
}

/** Recent Bookings list from GET /api/bookings?from=… with live status badges. */
export function recentBookings(options: RecentBookingsOptions): RecentBookings {
  const card = document.getElementById('recent-bookings') as HTMLElement
  const list = document.getElementById('recent-bookings-list') as HTMLElement
  const empty = document.getElementById('recent-bookings-empty') as HTMLElement
  const footer = document.getElementById('recent-bookings-footer') as HTMLElement
  const toggle = document.getElementById('recent-bookings-toggle') as HTMLButtonElement

  let bookings: Booking[] = []
  let lastBuildingId = ''
  let showAll = false

  function render(): void {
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

    footer.hidden = filtered.length <= DEFAULT_VISIBLE
    toggle.textContent = showAll ? 'Show Less' : `Show All (${filtered.length})`
    toggle.setAttribute('aria-expanded', String(showAll))
  }

  toggle.addEventListener('click', () => {
    showAll = !showAll
    render()
  })

  return {
    rerender: render,
    widget: {
      source: 'booking',
      load: (context: LoadContext) =>
        withStaleMark(card, context, async () => {
          const from = new Date(Date.now() - LOOKBACK_HOURS * MILLIS_PER_HOUR).toISOString()
          bookings = await getJson<Booking[]>('/api/bookings', {
            params: { from },
            signal: context.signal,
            timeoutMs: context.timeoutMs,
          })
          lastBuildingId = context.buildingId
          render()
        }),
    },
  }
}
