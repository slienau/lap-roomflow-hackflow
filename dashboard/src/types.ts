// Response shapes of the gateway API. Catalog: docs/services/catalog.md, analytics: docs/services/analytics.md#api, booking: docs/services/booking.md#api.

export interface Building {
  id: string
  name: string
  address: string
}

export interface Room {
  id: string
  buildingId: string
  name: string
  capacity: number
  type: string
  equipment: string[]
}

export type BookingStatus = 'CONFIRMED' | 'CHECKED_IN' | 'CANCELLED' | 'NO_SHOW'

export interface Booking {
  id: string
  roomId: string
  organizer: string
  title: string
  start: string
  end: string
  expectedAttendees: number
  status: BookingStatus
  createdAt: string
}

export interface Kpis {
  rooms: number
  bookingsToday: number
  roomsOccupiedNow: number
  /** Fraction 0.0–1.0, or null when there are no resolved bookings. */
  noShowRate7d: number | null
}

/** One room in the live occupancy view, as analytics' `RoomOccupancyResponse` declares it. */
export interface RoomOccupancy {
  roomId: string
  roomName: string
  buildingId: string
  capacity: number
  /** 0 while the room has no reading yet. */
  peopleCount: number
  /** `peopleCount / capacity`; null when analytics cannot compute it. */
  occupancyRatio: number | null
  /** UTC instant of the latest reading; null while the room has none, e.g. right after it was created. */
  readingAt: string | null
}

/** Bookings created on one calendar day in the campus time zone; `date` is `YYYY-MM-DD`. */
export interface BookingsPerDay {
  date: string
  count: number
}

/** Booked and used hours of one room in the requested window (GLOSSARY.md: booked hours, used hours). */
export interface BookedVsUsed {
  roomId: string
  roomName: string
  bookedHours: number
  usedHours: number
}

export interface TopRoom {
  roomId: string
  roomName: string
  bookingCount: number
  bookedHours: number
  /** Fraction 0.0–1.0 of the booked time the room was occupied; null when it has no booked time. */
  utilisation: number | null
}
